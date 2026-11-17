package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.application.dto.NoteAutoEndInfo
import com.heymoa.note.domain.AutoEndStatus
import com.heymoa.note.domain.BusinessDays
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.FollowupMailStatus
import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.note.domain.PausedMeetingSessionState
import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class PausedMeetingFollowupHandler(
    private val notes: NoteRepository,
    private val followups: PausedMeetingFollowupRepository,
    private val projects: ProjectReader,
    private val users: UserRepository,
    private val members: WorkspaceMemberRepository,
    private val settings: NotificationSettingsRepository,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val flags: FollowupFlagsHandler,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val productEvents: ProductEvents,
    private val testTraffic: TestTraffic,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    data class Locked(val note: Note, val row: PausedMeetingFollowup, val workspaceId: String)

    sealed interface NoteVerdict {
        data object Proceed : NoteVerdict

        data class Close(val reason: String) : NoteVerdict

        data class Hold(val reason: String) : NoteVerdict
    }

    sealed interface RecipientVerdict {
        data class Ok(val user: User) : RecipientVerdict

        data class Skip(val reason: String) : RecipientVerdict
    }

    fun lock(ref: FollowupRef): Locked? {
        val note = notes.findByIdForUpdate(ref.noteId) ?: return null
        val row = followups.findByIdForUpdate(ref.id) ?: return null
        check(row.noteId == ref.noteId) { "후속 행의 노트가 다릅니다: followupId=${ref.id}" }
        val workspaceId = projects.findById(note.projectId)?.workspaceId ?: return null
        return Locked(note, row, workspaceId)
    }

    fun noteVerdict(locked: Locked, kind: FollowupMail): NoteVerdict {
        if (kind == FollowupMail.NOTICE) return NoteVerdict.Proceed
        if (locked.note.meetingStatus ==
            MeetingStatus.ENDED
        ) {
            return NoteVerdict.Close(PausedMeetingFollowup.CLOSE_ENDED)
        }
        val sessions = sessionState(locked)
        return when {
            sessions.superseded -> NoteVerdict.Close(PausedMeetingFollowup.CLOSE_SUPERSEDED)

            sessions.hasOpenSession || locked.note.meetingStatus != MeetingStatus.PAUSED ->
                NoteVerdict.Hold(MeetingFollowupMetrics.HOLD_OPEN_SESSION)

            else -> NoteVerdict.Proceed
        }
    }

    fun sessionState(locked: Locked): PausedMeetingSessionState =
        followups.sessionState(locked.row.noteId, locked.row.pauseSessionId)

    fun update(row: PausedMeetingFollowup, now: Instant) = followups.update(row, now)

    fun close(locked: Locked, reason: String, now: Instant) {
        followups.update(locked.row.close(reason, now), now)
        afterCommit {
            metrics.closed(reason, 1)
            log.info(
                "중지 회의 후속 행 닫기 완료: noteId={}, followupId={}, reason={}",
                locked.row.noteId,
                locked.row.id,
                reason,
            )
        }
    }

    fun recipient(locked: Locked, kind: FollowupMail): RecipientVerdict {
        val userId =
            locked.row.recipientUserId ?: return RecipientVerdict.Skip(MeetingFollowupMetrics.SKIP_NO_RECIPIENT)
        val user = users.findById(userId) ?: return RecipientVerdict.Skip(MeetingFollowupMetrics.SKIP_NO_RECIPIENT)
        return when {
            user.email.isBlank() -> RecipientVerdict.Skip(MeetingFollowupMetrics.SKIP_NO_EMAIL)

            members.findByWorkspaceIdAndUserId(locked.workspaceId, userId) == null ->
                RecipientVerdict.Skip(MeetingFollowupMetrics.SKIP_NOT_MEMBER)

            !settings.find(userId).receives(notificationKind(kind), NotificationChannel.EMAIL) ->
                RecipientVerdict.Skip(MeetingFollowupMetrics.SKIP_MUTED)

            else -> RecipientVerdict.Ok(user)
        }
    }

    fun canAutoEnd(workspaceId: String, flags: FollowupFlags): Boolean = flags.autoEndExecute &&
        !properties.dryRun &&
        properties.allows(workspaceId) &&
        testTraffic.of { workspaceId } != Traffic.TEST

    fun announces(locked: Locked, flags: FollowupFlags): Boolean = canAutoEnd(locked.workspaceId, flags) &&
        locked.note.meetingStatus == MeetingStatus.PAUSED &&
        requesters.peek(locked.note) != null

    fun noteAutoEnd(note: Note, workspaceId: String): NoteAutoEndInfo? {
        val row = followups.findLatestByNoteId(requireNotNull(note.id)) ?: return null
        val endedAt = row.autoEndedAt
        if (row.autoEndStatus == AutoEndStatus.ENDED && endedAt != null) {
            return NoteAutoEndInfo(
                endedBy = MeetingEndedBy.SYSTEM,
                reason = MeetingEndReason.PAUSE_TIMEOUT,
                pausedAt = row.pausedAt,
                pausedBusinessDays = BusinessDays.between(row.pausedAt, endedAt),
            )
        }
        val announced = note.meetingStatus == MeetingStatus.PAUSED &&
            !row.isClosed &&
            row.autoEndAnnounced == true &&
            !row.reminder.isOpen &&
            row.autoEndStatus == AutoEndStatus.PENDING
        if (!announced || !canAutoEnd(workspaceId, flags.read())) return null
        return NoteAutoEndInfo(scheduledAt = row.autoEndDueAt)
    }

    fun autoEndFloor(settledAt: Instant): Instant = BusinessDays.plus(settledAt, 1)

    fun settle(
        locked: Locked,
        kind: FollowupMail,
        status: FollowupMailStatus,
        reason: String?,
        now: Instant,
        flags: FollowupFlags,
        announced: Boolean? = null,
    ): PausedMeetingFollowup {
        val row = locked.row
        val settled = if (kind == FollowupMail.REMINDER) {
            row.settleReminder(status, reason, now, announced ?: announces(locked, flags), autoEndFloor(now))
        } else {
            row.withMail(kind, requireNotNull(row.notice).settled(status, reason, now))
        }
        followups.update(settled, now)
        if (status == FollowupMailStatus.SKIPPED && reason != null) skipped(locked, kind, reason)
        if (row.autoEndStatus == AutoEndStatus.PENDING && settled.autoEndStatus == AutoEndStatus.SKIPPED) {
            autoEndSkipped(settled, requireNotNull(settled.autoEndReason))
        }
        return settled
    }

    fun autoEndSkipped(row: PausedMeetingFollowup, reason: String) = afterCommit {
        metrics.autoEndSkipped(reason)
        log.info("회의 자동 종료 건너뜀: noteId={}, followupId={}, reason={}", row.noteId, row.id, reason)
    }

    private fun skipped(locked: Locked, kind: FollowupMail, reason: String) {
        afterCommit {
            metrics.mailSkipped(mailKind(kind).name, reason)
            log.info(
                "중지 회의 메일 건너뜀: noteId={}, followupId={}, kind={}, reason={}",
                locked.row.noteId,
                locked.row.id,
                mailKind(kind),
                reason,
            )
        }
        val userId = locked.row.recipientUserId ?: return
        if (reason !in SKIP_EVENT_REASONS) return
        productEvents.record(
            ProductEvent(
                ProductEventName.NOTIFICATION_MAIL_SKIPPED,
                userId,
                locked.workspaceId,
                mapOf("kind" to mailKind(kind).name.lowercase(), "reason" to reason),
            ),
        )
    }

    companion object {
        const val CAP_GROUP = "paused_meeting"

        private val SKIP_EVENT_REASONS = setOf(
            MeetingFollowupMetrics.SKIP_NO_EMAIL,
            MeetingFollowupMetrics.SKIP_NOT_MEMBER,
            MeetingFollowupMetrics.SKIP_MUTED,
            MeetingFollowupMetrics.SKIP_RECIPIENT_INVALID,
            MeetingFollowupMetrics.SKIP_DELIVERY_FAILED,
        )

        fun mailKind(kind: FollowupMail): MailKind = when (kind) {
            FollowupMail.REMINDER -> MailKind.PAUSED_MEETING_REMINDER
            FollowupMail.NOTICE -> MailKind.MEETING_AUTO_END_NOTICE
        }

        fun notificationKind(kind: FollowupMail): NotificationKind = when (kind) {
            FollowupMail.REMINDER -> NotificationKind.MEETING_PAUSED_REMINDER
            FollowupMail.NOTICE -> NotificationKind.MEETING_AUTO_ENDED
        }
    }
}

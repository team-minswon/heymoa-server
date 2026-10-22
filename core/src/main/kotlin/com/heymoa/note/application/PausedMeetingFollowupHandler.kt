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

/**
 * 중지 회의 후속 행을 다루는 세 경로(메일 접수 틱·메일 소비자·자동 종료)가 함께 쓰는 재판정 (PRO-67 `state.md`).
 *
 * - **잠금 순서는 노트 → 후속 행 → 카운터**다. 행을 먼저 집고 노트를 잠그면 노트부터 잠그는 재개·종료와 교착한다.
 * - **닫기(폐기)는 셋뿐이다**: 사람이 종료함(`ended`), 실제 녹음이 시작된 더 새로운 세션(`superseded`), 노트 삭제(행이 CASCADE 로
 *   사라짐). 재개 시도 중·기능 꺼짐·허용 목록 밖은 닫지 않고 보류한다 — 닫으면 같은 중지가 영영 리마인더를 받지 못한다.
 * - **자동 종료 예고 판정은 한 함수**([announces])다. 메일의 예정 줄, 노트 응답의 예정 시각, 자동 종료 실행이 같은 판정을 쓴다.
 */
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

    /** 노트 → 행 순서로 잠근다. 노트가 지워졌으면 행도 CASCADE 로 사라졌으므로 null 이다. 부르는 쪽 트랜잭션 안에서만 부른다. */
    fun lock(ref: FollowupRef): Locked? {
        val note = notes.findByIdForUpdate(ref.noteId) ?: return null
        val row = followups.findByIdForUpdate(ref.id) ?: return null
        check(row.noteId == ref.noteId) { "후속 행의 노트가 다릅니다: followupId=${ref.id}" }
        val workspaceId = projects.findById(note.projectId)?.workspaceId ?: return null
        return Locked(note, row, workspaceId)
    }

    /**
     * 노트 상태로 가른다. 안내 메일([FollowupMail.NOTICE])은 자동 종료가 노트를 이미 닫은 뒤라 노트를 보지 않는다.
     * 노트가 `PAUSED` 가 아니면서 열린 세션도 없는 경우(짧은 경합)도 보류한다 — 다음 틱이 다시 본다.
     */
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

    /** 행을 닫고 저장한다. 닫힌 행은 두 축 모두 더 처리하지 않는다. */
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

    /**
     * 수신자를 다시 읽는다. 영구 사유(수신자 없음·이메일 없음·멤버 아님·설정 끔)면 건너뛴다. 떠난 사람에게 회의 제목이 새지 않게
     * **그 워크스페이스의 현재 멤버**인지 본다. 수신거부와 설정 끔은 같은 설정 값이라 가르지 않고 `muted` 하나로 센다.
     */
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

    /** 자동 종료를 지금 실행할 수 있는 운영 조건: 실행 플래그 켜짐, 시험 모드 아님, 허용 목록 안, 시험 워크스페이스 아님. */
    fun canAutoEnd(workspaceId: String, flags: FollowupFlags): Boolean = flags.autoEndExecute &&
        !properties.dryRun &&
        properties.allows(workspaceId) &&
        testTraffic.of { workspaceId } != Traffic.TEST

    /**
     * 자동 종료 예고 판정. ① 실행 조건([canAutoEnd]) ② 분석 요청자를 현재 멤버로 풀 수 있음(I15 해소기) ③ 이 회의가 아직 후보다
     * (중지 상태). 리마인더를 마감하는 시점에 한 번 정해 행에 남긴다.
     */
    fun announces(locked: Locked, flags: FollowupFlags): Boolean = canAutoEnd(locked.workspaceId, flags) &&
        locked.note.meetingStatus == MeetingStatus.PAUSED &&
        requesters.peek(locked.note) != null

    /**
     * 노트 응답의 자동 종료 정보(I19). 후속 행 조회가 하나 늘고, 예고된 중지 중 노트일 때만 운영 플래그를 한 번 더 읽는다
     * (예고한 뒤 기능을 끄면 지킬 수 없는 예정을 내지 않는다). 메일의 예정 줄·자동 종료 실행과 같은 [canAutoEnd] 를 쓴다.
     */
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

    /** 리마인더 마감에 붙는 자동 종료 기한 하한. 마감 시각 + 1영업일이다. */
    fun autoEndFloor(settledAt: Instant): Instant = BusinessDays.plus(settledAt, 1)

    /**
     * 메일 축을 마감하고 저장한다. 리마인더면 같은 자리에서 예고를 판정해 행에 남기고, 예고하지 않으면 자동 종료를 닫는다.
     * 건너뜀은 지표와 제품 사건(`notification_mail_skipped`, 수신자가 있을 때만)을 남긴다.
     */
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
        // 예고하지 않은 리마인더 마감이 자동 종료를 닫는 주된 경로다. 자동 종료 틱은 PENDING 만 보므로 여기서 센다
        if (row.autoEndStatus == AutoEndStatus.PENDING && settled.autoEndStatus == AutoEndStatus.SKIPPED) {
            autoEndSkipped(settled, requireNotNull(settled.autoEndReason))
        }
        return settled
    }

    /** 자동 종료를 하지 않기로 닫았다. 자동 종료 틱과 리마인더 마감이 함께 쓴다. 커밋된 뒤에만 센다. */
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
        /** 리마인더와 안내가 함께 세는 하루 상한 묶음. */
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

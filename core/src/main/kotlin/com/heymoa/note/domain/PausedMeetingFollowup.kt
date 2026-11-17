package com.heymoa.note.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class FollowupMailStatus { PENDING, SENT, SKIPPED }

enum class AutoEndStatus { PENDING, ENDED, SKIPPED }

enum class FollowupMail { REMINDER, NOTICE }

data class FollowupMailState(
    val status: FollowupMailStatus,
    val reason: String?,
    val deferReason: String?,
    val nextAttemptAt: Instant?,
    val queuedAt: Instant?,
    val settledAt: Instant?,
) {
    val isOpen: Boolean get() = status == FollowupMailStatus.PENDING

    fun queued(at: Instant) = copy(queuedAt = at)

    fun deferred(until: Instant, reason: String?) = copy(nextAttemptAt = until, deferReason = reason, queuedAt = null)

    fun released() = copy(queuedAt = null)

    fun settled(status: FollowupMailStatus, reason: String?, at: Instant): FollowupMailState {
        require(status != FollowupMailStatus.PENDING)
        return copy(status = status, reason = reason, queuedAt = null, settledAt = at)
    }

    companion object {
        fun pending(at: Instant) = FollowupMailState(FollowupMailStatus.PENDING, null, null, at, null, null)
    }
}

data class PausedMeetingFollowup(
    val id: String,
    val noteId: String,
    val pauseSessionId: String,
    val pausedAt: Instant,
    val recipientUserId: String?,
    val reminderDueAt: Instant,
    val reminder: FollowupMailState,
    val baseAutoEndDueAt: Instant,
    val autoEndDueAt: Instant,
    val autoEndAnnounced: Boolean?,
    val autoEndStatus: AutoEndStatus,
    val autoEndReason: String?,
    val autoEndGraceAt: Instant?,
    val autoEndedAt: Instant?,
    val notice: FollowupMailState?,
    val closedAt: Instant?,
    val closedReason: String?,
    val createdAt: Instant,
) {
    val isClosed: Boolean get() = closedAt != null

    fun mail(kind: FollowupMail): FollowupMailState? = if (kind == FollowupMail.REMINDER) reminder else notice

    fun withMail(kind: FollowupMail, state: FollowupMailState) =
        if (kind == FollowupMail.REMINDER) copy(reminder = state) else copy(notice = state)

    fun close(reason: String, at: Instant) = copy(closedAt = at, closedReason = reason)

    fun bumpAutoEndDue(candidate: Instant) = copy(autoEndDueAt = maxOf(autoEndDueAt, candidate))

    fun settleReminder(
        status: FollowupMailStatus,
        reason: String?,
        at: Instant,
        announced: Boolean,
        graceDue: Instant,
    ): PausedMeetingFollowup {
        val settled = copy(reminder = reminder.settled(status, reason, at), autoEndAnnounced = announced)
            .bumpAutoEndDue(graceDue)
        return if (announced) {
            settled
        } else {
            settled.copy(autoEndStatus = AutoEndStatus.SKIPPED, autoEndReason = NOT_ANNOUNCED)
        }
    }

    fun autoEnded(at: Instant, noticeAt: Instant) = copy(
        autoEndStatus = AutoEndStatus.ENDED,
        autoEndedAt = at,
        notice = FollowupMailState.pending(noticeAt),
    )

    fun autoEndSkipped(reason: String) = copy(autoEndStatus = AutoEndStatus.SKIPPED, autoEndReason = reason)

    fun graced(until: Instant): PausedMeetingFollowup {
        check(autoEndGraceAt == null) { "완충은 행당 한 번입니다: followupId=$id" }
        return bumpAutoEndDue(until).copy(autoEndGraceAt = until)
    }

    companion object {
        const val NOT_ANNOUNCED = "not_announced"
        const val NO_ANALYSIS_REQUESTER = "no_analysis_requester"
        const val CLOSE_ENDED = "ended"
        const val CLOSE_SUPERSEDED = "superseded"

        fun idleDays(pausedAt: Instant, now: Instant): Int = maxOf(
            1L,
            ChronoUnit.DAYS.between(
                pausedAt.atZone(SERVICE_ZONE).toLocalDate(),
                now.atZone(SERVICE_ZONE).toLocalDate(),
            ),
        ).toInt()
    }
}

data class PausedMeetingSessionState(
    val hasOpenSession: Boolean,
    val superseded: Boolean,
    val latestSessionCreatedAt: Instant?,
)

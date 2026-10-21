package com.heymoa.note.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 리마인더·안내 메일 한 축의 상태(PRO-67 `state.md`). 이월은 상태가 아니다 — `PENDING` 으로 남고 다음 시도 시각만 옮긴다. */
enum class FollowupMailStatus { PENDING, SENT, SKIPPED }

enum class AutoEndStatus { PENDING, ENDED, SKIPPED }

/** 후속 행이 보내는 메일 두 통. 같은 수신자·같은 하루 상한 묶음·같은 설정 항목을 쓴다. */
enum class FollowupMail { REMINDER, NOTICE }

/**
 * 메일 한 축(`reminder_*` 또는 `notice_*`). [queuedAt] 은 상태가 아니라 접수 표식이다 — 값이 있으면 접수 틱이 다시 접수하지 않고,
 * 소비자는 메시지가 실은 표식과 같을 때만 처리한다. [deferReason] 은 리마인더에만 열이 있다.
 */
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

    /** 이월. 마감하지 않는다 — 자동 종료 기한 계산이 채워지지 않은 마감 시각을 오해하지 않게. */
    fun deferred(until: Instant, reason: String?) = copy(nextAttemptAt = until, deferReason = reason, queuedAt = null)

    /** 보류. 행을 바꾸지 않고 접수 표식만 지워 다음 틱이 같은 행을 다시 읽게 한다. */
    fun released() = copy(queuedAt = null)

    fun settled(status: FollowupMailStatus, reason: String?, at: Instant): FollowupMailState {
        require(status != FollowupMailStatus.PENDING)
        return copy(status = status, reason = reason, queuedAt = null, settledAt = at)
    }

    companion object {
        fun pending(at: Instant) = FollowupMailState(FollowupMailStatus.PENDING, null, null, at, null, null)
    }
}

/**
 * 중지 한 번의 후속 일정(`paused_meeting_followups` 한 행). 노트 → 이 행 순서로 잠근 뒤 읽고, 바꾼 뒤 저장한다.
 * [autoEndDueAt] 은 뒤로만 움직인다([bumpAutoEndDue]). 줄어드는 갱신은 없다(DB CHECK 도 고정 기한 아래를 막는다).
 */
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

    /**
     * 리마인더 마감과 함께 예고 여부를 한 번 정한다. 예고하지 않으면 같은 자리에서 자동 종료를 `SKIPPED(not_announced)` 로 닫는다 —
     * 약속하지 않은 종료를 하지 않는다. 마감 시각 + [graceDue] 로 자동 종료 기한을 올린다.
     */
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

    /** 자동 종료가 끝났다. 같은 자리에서 안내 메일 단계를 연다 — 메일의 결과는 종료를 되돌리지 않는다. */
    fun autoEnded(at: Instant, noticeAt: Instant) = copy(
        autoEndStatus = AutoEndStatus.ENDED,
        autoEndedAt = at,
        notice = FollowupMailState.pending(noticeAt),
    )

    fun autoEndSkipped(reason: String) = copy(autoEndStatus = AutoEndStatus.SKIPPED, autoEndReason = reason)

    /** 완충은 행당 한 번이다. 쓴 뒤의 열린 세션은 보류 규칙으로만 다룬다. */
    fun graced(until: Instant): PausedMeetingFollowup {
        check(autoEndGraceAt == null) { "완충은 행당 한 번입니다: followupId=$id" }
        return bumpAutoEndDue(until).copy(autoEndGraceAt = until)
    }

    companion object {
        const val NOT_ANNOUNCED = "not_announced"
        const val NO_ANALYSIS_REQUESTER = "no_analysis_requester"
        const val CLOSE_ENDED = "ended"
        const val CLOSE_SUPERSEDED = "superseded"

        /** 중지한 날부터 센 실제 일수(KST 날짜 차이). 같은 날이어도 1일째다. 메일 본문과 제품 사건의 `idle_days` 가 같이 쓴다. */
        fun idleDays(pausedAt: Instant, now: Instant): Int = maxOf(
            1L,
            ChronoUnit.DAYS.between(
                pausedAt.atZone(SERVICE_ZONE).toLocalDate(),
                now.atZone(SERVICE_ZONE).toLocalDate(),
            ),
        ).toInt()
    }
}

/** 잠근 노트에서 다시 읽은 세션 사정. 후속 행의 중지 세션을 기준으로 센다. */
data class PausedMeetingSessionState(
    /** READY·ACTIVE 세션이 있다(재개 시도 중) */
    val hasOpenSession: Boolean,
    /** 중지 세션보다 늦게 녹음이 시작된 세션이 있다 */
    val superseded: Boolean,
    /** READY 를 포함해 가장 최근에 만든 세션의 생성 시각 */
    val latestSessionCreatedAt: Instant?,
)

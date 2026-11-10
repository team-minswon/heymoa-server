package com.heymoa.onboardingmail.application

import java.time.Instant

interface OnboardingMailScheduleRepository {
    /** [since] 이후에 가입했는데 예약 행이 아직 없는 사용자. 오래된 가입 순이다. */
    fun usersMissingSchedule(since: Instant, limit: Int): List<SignedUp>

    /** 이미 있으면 아무것도 하지 않는다. 새로 만들었으면 참이다. */
    fun insertIfAbsent(userId: String, sendAt: Instant): Boolean

    /** 시각이 지난 `PENDING` 행의 사용자 id. 잠그지 않는다. 오래 기다린 순이다. */
    fun dueUserIds(now: Instant, limit: Int): List<String>

    /** [status] 이고 [before] 보다 오래된 표식(QUEUED 는 queued_at, SENDING 은 attempted_at)을 가진 행의 사용자 id. */
    fun staleUserIds(status: Status, before: Instant, limit: Int): List<String>

    /** 그 사용자의 행을 잠근다(호출자 트랜잭션 안). [skipLocked] 면 다른 작업이 쥔 행은 없는 것으로 본다. */
    fun lock(userId: String, skipLocked: Boolean = false): Row?

    fun markQueued(userId: String, queuedAt: Instant)

    fun markSending(userId: String, at: Instant)

    fun markSent(userId: String, at: Instant)

    /** `SKIPPED`(보내면 안 되는 사람)나 `FAILED`(보내지 못했거나 결과를 모름)로 마감한다. */
    fun close(userId: String, status: Status, reason: String)

    /** 접수를 거두고 다음 발송 창을 기다린다. */
    fun requeue(userId: String)

    enum class Status { PENDING, QUEUED, SENDING, SENT, SKIPPED, CANCELLED, FAILED }

    data class Row(val userId: String, val status: Status, val queuedAt: Instant?)

    data class SignedUp(val userId: String, val createdAt: Instant)
}

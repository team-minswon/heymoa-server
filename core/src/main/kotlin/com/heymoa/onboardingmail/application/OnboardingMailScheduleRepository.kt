package com.heymoa.onboardingmail.application

import java.time.Instant

interface OnboardingMailScheduleRepository {
    /** [since] 이후에 가입했는데 예약 행이 아직 없는 사용자. 오래된 가입 순이다. */
    fun usersMissingSchedule(since: Instant, limit: Int): List<SignedUp>

    /** 이미 있으면 아무것도 하지 않는다. 새로 만들었으면 참이다. */
    fun insertIfAbsent(userId: String, sendAt: Instant): Boolean

    /** 시각이 지난 `PENDING` 행의 사용자 id. 잠그지 않는다. */
    fun dueUserIds(now: Instant, limit: Int): List<String>

    /** 그 사용자의 `PENDING` 행을 잠근다. 다른 작업이 쥐었거나 이미 처리됐으면 거짓이다. 호출자 트랜잭션 안에서 쓴다. */
    fun lockPending(userId: String): Boolean

    fun markSent(userId: String, at: Instant)

    fun markSkipped(userId: String, reason: String)

    data class SignedUp(val userId: String, val createdAt: Instant)
}

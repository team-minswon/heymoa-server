package com.heymoa.billing.application

import java.time.Duration
import java.time.Instant

/**
 * 같은 멱등키로 금전·발급 요청을 다시 보내도 되는 기간. [window] 가 null 이면 **재전송 금지**다 — PG 가 재전송을 보장한다고 확인하지
 * 못한 것(페이플)을 「지원」으로 숨기지 않고 기능 제한으로 둔다. 금지거나 기한이 지나면 mutation 을 보내지 않고 조회만 한다.
 *
 * 기한은 첫 전송 시각부터 센다. 첫 전송 시각은 PG 가 받은 시각보다 이를 수 있어, 그 시각으로 재면 보장 기한을 늘려 잡지 않는다.
 */
data class MutationRetryPolicy(val window: Duration?) {
    init {
        require(window == null || (!window.isNegative && !window.isZero)) { "재전송 기간은 양수여야 합니다: $window" }
    }

    /** 첫 전송을 기록할 때 함께 저장할 마지막 재전송 시각. 금지면 null 이다. */
    fun deadlineFor(firstDispatchedAt: Instant): Instant? = window?.let { firstDispatchedAt + it }

    /**
     * 지금 요청을 (다시) 보내도 되는가. 아직 안 보냈으면([firstDispatchedAt] 이 null) 첫 전송이라 늘 된다.
     * 기한 시각 자체는 이미 지난 것으로 본다 — 보장 끝자락에 보내지 않는다.
     */
    fun mayResend(firstDispatchedAt: Instant?, now: Instant): Boolean {
        if (firstDispatchedAt == null) return true
        val deadline = deadlineFor(firstDispatchedAt) ?: return false
        return now < deadline
    }

    /**
     * 첫 전송 때 굳힌 기한([recordedDeadline])과 지금 정책을 함께 본다 — 좁은 쪽을 따른다. 정책이 나중에 재전송을 막으면(페이플) 굳힌
     * 기한이 남아 있어도 보내지 않고, 정책이 넓어져도 굳힌 기한을 늘려 잡지 않는다.
     */
    fun mayResend(firstDispatchedAt: Instant?, recordedDeadline: Instant?, now: Instant): Boolean =
        firstDispatchedAt == null ||
            (recordedDeadline != null && now < recordedDeadline && mayResend(firstDispatchedAt, now))

    companion object {
        val NO_RESEND = MutationRetryPolicy(null)
    }
}

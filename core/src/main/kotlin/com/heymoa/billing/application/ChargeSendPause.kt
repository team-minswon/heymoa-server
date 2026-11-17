package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class ChargeSendPause(private val properties: BillingProperties) {
    private val log = LoggerFactory.getLogger(javaClass)

    private var consecutive = 0L
    private var pausedUntil: Instant? = null

    @Synchronized
    fun isPaused(now: Instant): Boolean = pausedUntil?.let { now < it } ?: false

    @Synchronized
    fun recordUnknown(now: Instant) {
        consecutive++
        val pause = properties.recheckAfter(consecutive)
        pausedUntil = now + pause
        log.warn("결제 승인 전송 보류 완료: consecutiveCount={}, pauseSeconds={}", consecutive, pause.seconds)
    }

    @Synchronized
    fun recordSettled() {
        consecutive = 0
        pausedUntil = null
    }
}

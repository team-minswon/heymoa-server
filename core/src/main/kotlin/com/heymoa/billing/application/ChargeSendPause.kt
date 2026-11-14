package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 승인이 결과 불명이면 다음 승인 전송을 잠시 쉰다. PG 나 상점 설정이 아플 때 결과 불명(사람 손으로 넘어갈 수 있는 상태)이 예정된 승인 수만큼
 * 생기는 것을 막는다. 승인 스레드가 하나라 묶음만 멈춰서는 속도가 같으므로 쉬는 시간이 핵심이다.
 *
 * 연속 결과 불명 n 번째면 [BillingProperties.recheckAfter] (n) 만큼(1분 × min(n, 10)) 쉬고, 확정 결과(승인·거절) 하나면 바로 풀린다.
 * 조회 복구의 결과는 보류와 무관하다. 실행 tick 과 복구 tick 스레드가 함께 만지므로 동기화한다.
 *
 * shortcut: 인스턴스마다 따로 센다(공유 저장소 없음), 인스턴스 수만큼 결과 불명이 생기는 것이 문제가 되면 DB·Valkey 로 옮긴다
 */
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

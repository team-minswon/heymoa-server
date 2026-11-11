package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * 실행 tick. 예정 시각이 된 발급 대기 setup 을 발급하고, 그다음 PENDING 승인 시도를 실행한다 — 같은 tick 에서 발급 결과가 만든 첫 승인까지
 * 이어진다. 조회·complete 재호출은 실행을 트리거하지 않고 이 tick 만이 한다. **TX 를 열지 않는다**(claim·결과는 각자 짧은 TX).
 * [now] 는 시험이 리스·기한을 앞당겨 보려고 넘긴다. 처리한 건수를 돌려준다.
 */
@Service
class RunBillingTickService(
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val issue: IssueBillingKeyHandler,
    private val charge: ChargeAttemptHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(now: Instant = clock.instant()): Int {
        val leaseUntil = now + properties.lease
        val issued = setups.claimDue(now, leaseUntil, properties.claimBatchSize)
            .count { runCatching { issue.issue(it, now) }.onFailure { e -> failed("setupId", it.id, e) }.isSuccess }
        val charged = attempts.claimDue(now, leaseUntil, properties.claimBatchSize)
            .count { runCatching { charge.charge(it, now) }.onFailure { e -> failed("attemptId", it.id, e) }.isSuccess }
        if (issued + charged > 0) log.info("결제 실행 tick 완료: setupCount={}, attemptCount={}", issued, charged)
        return issued + charged
    }

    // 실패한 건은 리스가 지나면 복구 tick 이 다시 집는다
    private fun failed(key: String, id: String?, e: Throwable) =
        log.warn("결제 실행 실패: {}={}, exception={}", key, id, e.javaClass.simpleName)
}

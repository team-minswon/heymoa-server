package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * 복구 tick. 리스가 지난 ISSUING·PROCESSING 과 다시 볼 때가 된 ISSUE_UNKNOWN·UNKNOWN 을 집는다. 승인은 조회부터 하고, 재전송은 기한
 * 안에서 같은 키로만 한다. 리스 만료는 실패 확정이 아니다. **TX 를 열지 않는다.** [now] 는 시험이 시각을 앞당겨 보려고 넘긴다.
 */
@Service
class RecoverBillingTickService(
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
        val issued = setups.claimRecoverable(now, leaseUntil, properties.claimBatchSize)
            .count { runCatching { issue.issue(it, now) }.onFailure { e -> failed("setupId", it.id, e) }.isSuccess }
        val recovered = attempts.claimRecoverable(now, leaseUntil, properties.claimBatchSize)
            .count {
                runCatching { charge.recover(it, now) }.onFailure { e -> failed("attemptId", it.id, e) }.isSuccess
            }
        if (issued + recovered > 0) log.info("결제 복구 tick 완료: setupCount={}, attemptCount={}", issued, recovered)
        return issued + recovered
    }

    private fun failed(key: String, id: String?, e: Throwable) =
        log.warn("결제 복구 실패: {}={}, exception={}", key, id, e.javaClass.simpleName)
}

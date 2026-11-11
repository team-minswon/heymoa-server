package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 실행 tick. 예정 시각이 된 발급 대기 setup 을 발급하고, 그다음 PENDING 승인 시도, 그다음 PENDING 환불을 실행한다 — 같은 tick 에서
 * 발급 결과가 만든 첫 승인, 그 승인 결과가 만든 보상 환불까지 이어진다. 집행 목록이 비면 아무 SQL 도 없이 바로 끝난다. 조회·complete 재호출은 실행을 트리거하지 않고 이 tick 만이 한다. 집행 대상 공간의 것만 집는다.
 *
 * **트랜잭션 밖에서만 부른다**(claim·결과는 각자 짧은 TX). 상위 TX 가 있으면 claim·PG 호출·결과가 한 TX 에 묶여 HTTP 동안 잠금을 쥐므로
 * 시작하지 않고 거절한다. 시각은 처리하는 자리마다 [Clock] 에서 다시 읽는다. 처리한 건수를 돌려준다.
 */
@Service
class RunBillingTickService(
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val issue: IssueBillingKeyHandler,
    private val charge: ChargeAttemptHandler,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 시험이 리스·기한을 앞당겨 보려고 [now] 만큼 옮긴 시계로 돈다. 시계는 그 뒤에도 흐른다. */
    operator fun invoke(now: Instant): Int = invoke(Clock.offset(clock, Duration.between(clock.instant(), now)))

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 실행 tick 은 트랜잭션 밖에서 불러야 합니다" }
        val enforced = properties.enforcedWorkspaceIds
        // 집행 공간이 없으면 새로 시작할 일이 없다(운영 기본값). SQL 없이 끝낸다 — 보상 환불은 복구 tick 이 집는다
        if (enforced.isEmpty()) return 0
        val issueAt = clock.instant()
        val issued = setups.claimDue(issueAt, issueAt + properties.lease, properties.claimBatchSize, enforced)
            .count { runCatching { issue.issue(it, clock) }.onFailure { e -> failed("setupId", it.id, e) }.isSuccess }
        val chargeAt = clock.instant()
        val charged = attempts.claimDue(chargeAt, chargeAt + properties.lease, properties.claimBatchSize, enforced)
            .count {
                runCatching { charge.charge(it, clock) }.onFailure { e -> failed("attemptId", it.id, e) }.isSuccess
            }
        val refundAt = clock.instant()
        val refunded = refunds.claimDue(refundAt, refundAt + properties.lease, properties.claimBatchSize, enforced)
            .count {
                runCatching { refund.cancel(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        val total = issued + charged + refunded
        if (total > 0) {
            log.info(
                "결제 실행 tick 완료: setupCount={}, attemptCount={}, refundCount={}",
                issued,
                charged,
                refunded,
            )
        }
        return total
    }

    // 실패한 건은 리스가 지나면 복구 tick 이 다시 집는다
    private fun failed(key: String, id: String?, e: Throwable) =
        log.warn("결제 실행 실패: {}={}, exception={}", key, id, e.javaClass.simpleName)
}

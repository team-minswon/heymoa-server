package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 복구 tick. 리스가 지난 ISSUING·PROCESSING 과 다시 볼 때가 된 ISSUE_UNKNOWN·UNKNOWN 을 집는다(승인 시도·환불). 승인은 조회부터 하고, 재전송은 기한
 * 안에서 같은 키로만 한다. 리스 만료는 실패 확정이 아니다. 이미 보낸 승인은 집행 대상이 아니어도 조회로 확정한다.
 * **트랜잭션 밖에서만 부른다**([RunBillingTickService] 와 같은 이유).
 */
@Service
class RecoverBillingTickService(
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val issue: IssueBillingKeyHandler,
    private val charge: ChargeAttemptHandler,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 시험이 리스·기한을 앞당겨 보려고 [now] 만큼 옮긴 시계로 돈다. 시계는 그 뒤에도 흐른다. */
    operator fun invoke(now: Instant): Int = invoke(Clock.offset(clock, Duration.between(clock.instant(), now)))

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 복구 tick 은 트랜잭션 밖에서 불러야 합니다" }
        val enforced = properties.enforcedWorkspaceIds
        val issueAt = clock.instant()
        val issued = setups.claimRecoverable(issueAt, issueAt + properties.lease, properties.claimBatchSize, enforced)
            .count { runCatching { issue.issue(it, clock) }.onFailure { e -> failed("setupId", it.id, e) }.isSuccess }
        val recoverAt = clock.instant()
        val recovered = attempts.claimRecoverable(
            recoverAt,
            recoverAt + properties.lease,
            properties.claimBatchSize,
            enforced,
        )
            .count {
                runCatching { charge.recover(it, clock) }.onFailure { e -> failed("attemptId", it.id, e) }.isSuccess
            }
        val refundAt = clock.instant()
        val refunded = refunds.claimRecoverable(
            refundAt,
            refundAt + properties.lease,
            properties.claimBatchSize,
            enforced,
        )
            .count {
                runCatching { refund.recover(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        // 빌링키 삭제는 집행 목록과 무관하다 — 공간이 지워졌거나 목록에서 빠져도 지운다
        val deleted = keyDeletion.deleteDue(clock)
        val total = issued + recovered + refunded + deleted
        if (total > 0) {
            log.info(
                "결제 복구 tick 완료: setupCount={}, attemptCount={}, refundCount={}, keyDeletionCount={}",
                issued,
                recovered,
                refunded,
                deleted,
            )
        }
        return total
    }

    private fun failed(key: String, id: String?, e: Throwable) =
        log.warn("결제 복구 실패: {}={}, exception={}", key, id, e.javaClass.simpleName)
}

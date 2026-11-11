package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 복구 tick. 리스가 지난 ISSUING·PROCESSING 과 다시 볼 때가 된 ISSUE_UNKNOWN·UNKNOWN 을 집는다(승인 시도·환불). 승인은 조회부터 하고, 재전송은 기한
 * 안에서 같은 키로만 한다. 리스 만료는 실패 확정이 아니다. 이미 보낸 승인은 집행 대상이 아니어도 조회로 확정한다. 끝에서 만료된 시작 전
 * 등록을 닫고(`billing.setup-ttl`) 결제 이상 감시를 돈다([WatchBillingHandler]).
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
    private val expireSetups: ExpireBillingSetupsHandler,
    private val watch: WatchBillingHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)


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
        val expired = expireSetups.expire(clock.instant())
        // 이 tick 이 처리한 뒤의 상태를 센다. 밀린 일·수동 확인·불변식 위반이 있으면 ERROR 한 줄(같은 건수는 한 시간에 한 번)
        watch.watch(clock.instant())
        val total = issued + recovered + refunded + deleted + expired
        if (total > 0) {
            log.info(
                "결제 복구 tick 완료: setupCount={}, attemptCount={}, refundCount={}, keyDeletionCount={}, expiredSetupCount={}",
                issued,
                recovered,
                refunded,
                deleted,
                expired,
            )
        }
        return total
    }

    private fun failed(key: String, id: String?, e: Throwable) =
        log.warn("결제 복구 실패: {}={}, exception={}", key, id, e.javaClass.simpleName)
}

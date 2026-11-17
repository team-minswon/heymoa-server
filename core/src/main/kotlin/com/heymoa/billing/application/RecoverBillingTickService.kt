package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

@Service
class RecoverBillingTickService(
    private val attempts: PaymentAttemptRepository,
    private val charge: ChargeAttemptHandler,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val expireSetups: ExpireBillingSetupsHandler,
    private val properties: BillingProperties,
    private val gate: BillingWorkerGate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastUnexpected: String? = null

    @Volatile
    private var unexpectedInTick = false

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 복구 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val recoverAt = clock.instant()
        val recovered = attempts.claimRecoverable(recoverAt, recoverAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching {
                    charge.recover(it, clock)
                }.onFailure { e -> failed("attemptId", it.id, e) }.getOrDefault(false)
            }
        val refundAt = clock.instant()
        val refunded = refunds.claimRecoverable(refundAt, refundAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching { refund.recover(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        val deleted = keyDeletion.deleteDue(clock)
        val expired = expireSetups.expire(clock.instant())
        if (!unexpectedInTick) lastUnexpected = null
        val total = recovered + refunded + deleted + expired
        if (total > 0) {
            log.info(
                "결제 복구 tick 완료: attemptCount={}, refundCount={}, keyDeletionCount={}, expiredSetupCount={}",
                recovered,
                refunded,
                deleted,
                expired,
            )
        }
        return total
    }

    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 복구 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 복구 실패: {}={}, exception={}", key, id, name)
        }
    }
}

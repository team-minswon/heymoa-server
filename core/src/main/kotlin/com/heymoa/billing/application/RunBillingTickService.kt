package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

@Service
class RunBillingTickService(
    private val attempts: PaymentAttemptRepository,
    private val charge: ChargeAttemptHandler,
    private val pause: ChargeSendPause,
    private val refunds: RefundRepository,
    private val refund: CancelRefundHandler,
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
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 실행 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val chargeAt = clock.instant()
        val due = if (pause.isPaused(chargeAt)) {
            emptyList()
        } else {
            attempts.claimDue(chargeAt, chargeAt + properties.lease, properties.claimBatchSize)
        }
        val charged = due.count {
            runCatching {
                charge.charge(it, clock)
            }.onFailure { e -> failed("attemptId", it.id, e) }.getOrDefault(false)
        }
        val refundAt = clock.instant()
        val refunded = refunds.claimDue(refundAt, refundAt + properties.lease, properties.claimBatchSize)
            .count {
                runCatching { refund.cancel(it, clock) }.onFailure { e -> failed("refundId", it.id, e) }.isSuccess
            }
        if (!unexpectedInTick) lastUnexpected = null
        val total = charged + refunded
        if (total > 0) {
            log.info(
                "결제 실행 tick 완료: attemptCount={}, refundCount={}",
                charged,
                refunded,
            )
        }
        return total
    }

    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 실행 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 실행 실패: {}={}, exception={}", key, id, name)
        }
    }
}

package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

@Service
class RecoverBillingChargeTickService(
    private val attempts: PaymentAttemptRepository,
    private val charge: ChargeAttemptHandler,
    private val properties: BillingProperties,
    private val gate: BillingWorkerGate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastUnexpected: String? = null

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 승인 복구 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        var unexpected = false
        var recovered = 0
        var claims = 0
        while (claims++ < properties.claimBatchSize) {
            val now = clock.instant()
            val claimed = attempts.claimRecoverable(now, now + properties.lease, 1).singleOrNull() ?: break
            runCatching { charge.recover(claimed, clock) }
                .onSuccess { if (it) recovered++ }
                .onFailure { e -> unexpected = failed(claimed.id, e) || unexpected }
        }
        if (!unexpected) lastUnexpected = null
        if (recovered > 0) log.info("결제 승인 복구 tick 완료: attemptCount={}", recovered)
        return recovered
    }

    private fun failed(id: String?, e: Throwable): Boolean {
        val name = e.javaClass.simpleName
        if (e is BaseException) {
            log.warn("결제 승인 복구 실패: attemptId={}, exception={}", id, name)
            return false
        }
        if (name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 승인 복구 실패: attemptId={}, exception={}", id, name, e)
        } else {
            log.warn("결제 승인 복구 실패: attemptId={}, exception={}", id, name)
        }
        return true
    }
}

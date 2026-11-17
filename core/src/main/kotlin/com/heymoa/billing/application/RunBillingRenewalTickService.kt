package com.heymoa.billing.application

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

@Service
class RunBillingRenewalTickService(
    private val subscriptions: SubscriptionRepository,
    private val renewals: RenewSubscriptionHandler,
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
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 갱신 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        unexpectedInTick = false
        val now = clock.instant()
        val renewed = subscriptions.findRenewalDueIds(
            now,
            now - properties.renewalOverdueAfter,
            properties.plan.policyVersion,
            properties.claimBatchSize,
        )
            .count { id ->
                runCatching { renewals.renew(id, clock.instant()) }
                    .onFailure { failed("subscriptionId", id, it) }
                    .getOrDefault(false)
            }
        if (!unexpectedInTick) lastUnexpected = null
        if (renewed > 0) log.info("결제 갱신 tick 완료: count={}", renewed)
        return renewed
    }

    private fun failed(key: String, id: String?, e: Throwable) {
        val name = e.javaClass.simpleName
        if (e !is BaseException) unexpectedInTick = true
        if (e !is BaseException && name != lastUnexpected) {
            lastUnexpected = name
            log.warn("결제 갱신 실패: {}={}, exception={}", key, id, name, e)
        } else {
            log.warn("결제 갱신 실패: {}={}, exception={}", key, id, name)
        }
    }
}

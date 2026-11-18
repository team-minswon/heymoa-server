package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingExecuteWakePort
import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.RecoverBillingChargeTickService
import com.heymoa.billing.application.RecoverBillingTickService
import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.RunBillingWatchTickService
import com.heymoa.shared.infra.BILLING_CHARGE_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_WATCH_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicBoolean

@Component
class BillingTickScheduler(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val recoverBillingChargeTickService: RecoverBillingChargeTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val runBillingWatchTickService: RunBillingWatchTickService,
    private val metrics: BillingMetrics,
    @param:Qualifier(BILLING_EXECUTE_SCHEDULER) private val executeScheduler: ThreadPoolTaskScheduler,
) : BillingExecuteWakePort {
    private val log = LoggerFactory.getLogger(javaClass)

    private val wakePending = AtomicBoolean(false)

    @Volatile
    private var lastExecuteFailure: String? = null

    @Volatile
    private var lastRecoverFailure: String? = null

    @Volatile
    private var lastChargeRecoverFailure: String? = null

    @Volatile
    private var lastRenewFailure: String? = null

    @Volatile
    private var lastWatchFailure: String? = null

    @Scheduled(fixedDelayString = "\${billing.tick.execute-interval:PT5S}", scheduler = BILLING_EXECUTE_SCHEDULER)
    fun execute() {
        runCatching { runBillingTickService() }
            .onSuccess { lastExecuteFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_EXECUTE, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastExecuteFailure) log.warn("결제 실행 tick 실패: exception={}", type)
                lastExecuteFailure = type
            }
    }

    override fun wake() {
        if (!wakePending.compareAndSet(false, true)) return
        try {
            executeScheduler.execute {
                wakePending.set(false)
                runCatching { runBillingTickService() }
                    .onFailure { if (it is Error) throw it }
                    .onFailure { log.warn("결제 실행 깨우기 실패: exception={}", it.javaClass.simpleName) }
            }
        } catch (e: RuntimeException) {
            wakePending.set(false)
            log.warn("결제 실행 깨우기 거절: exception={}", e.javaClass.simpleName)
        }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.recover-interval:PT30S}", scheduler = BILLING_RECOVER_SCHEDULER)
    fun recover() {
        runCatching { recoverBillingTickService() }
            .onSuccess { lastRecoverFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RECOVER, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRecoverFailure) log.warn("결제 복구 tick 실패: exception={}", type)
                lastRecoverFailure = type
            }
    }

    @Scheduled(
        fixedDelayString = "\${billing.tick.charge-recover-interval:PT5S}",
        scheduler = BILLING_CHARGE_RECOVER_SCHEDULER,
    )
    fun recoverCharges() {
        runCatching { recoverBillingChargeTickService() }
            .onSuccess { lastChargeRecoverFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_CHARGE_RECOVER, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastChargeRecoverFailure) log.warn("결제 승인 복구 tick 실패: exception={}", type)
                lastChargeRecoverFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.watch-interval:PT30S}", scheduler = BILLING_WATCH_SCHEDULER)
    fun watch() {
        runCatching { runBillingWatchTickService() }
            .onSuccess { lastWatchFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_WATCH, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastWatchFailure) log.warn("결제 감시 tick 실패: exception={}", type)
                lastWatchFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.renew-interval:PT1M}", scheduler = BILLING_RENEW_SCHEDULER)
    fun renew() {
        runCatching { runBillingRenewalTickService() }
            .onSuccess { lastRenewFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RENEW, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRenewFailure) log.warn("결제 갱신 tick 실패: exception={}", type)
                lastRenewFailure = type
            }
    }
}

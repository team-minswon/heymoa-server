package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.RecoverBillingTickService
import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 결제 worker 의 시계(contract.md 「worker」). 발급·승인을 실행하는 손은 이 tick 들뿐이다 — 조회·complete 재호출은 실행을 트리거하지 않는다.
 * 집행 목록도 결제 행도 없으면(운영 기본값) 각 tick 이 존재 확인 한 번으로 0건으로 끝난다. 간격은 `billing.tick.*`.
 */
@Component
class BillingTickScheduler(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 tick 이어지면 유형이 바뀔 때만 적는다. 다음 tick 이 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastExecuteFailure: String? = null

    @Volatile
    private var lastRecoverFailure: String? = null

    @Volatile
    private var lastRenewFailure: String? = null

    @Scheduled(fixedDelayString = "\${billing.tick.execute-interval:PT5S}", scheduler = BILLING_EXECUTE_SCHEDULER)
    fun execute() {
        runCatching { runBillingTickService() }
            .onSuccess { lastExecuteFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_EXECUTE, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastExecuteFailure) log.warn("결제 실행 tick 실패: exception={}", type)
                lastExecuteFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.recover-interval:PT30S}", scheduler = BILLING_RECOVER_SCHEDULER)
    fun recover() {
        runCatching { recoverBillingTickService() }
            .onSuccess { lastRecoverFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RECOVER, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRecoverFailure) log.warn("결제 복구 tick 실패: exception={}", type)
                lastRecoverFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.renew-interval:PT1M}", scheduler = BILLING_RENEW_SCHEDULER)
    fun renew() {
        runCatching { runBillingRenewalTickService() }
            .onSuccess { lastRenewFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RENEW, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRenewFailure) log.warn("결제 갱신 tick 실패: exception={}", type)
                lastRenewFailure = type
            }
    }
}

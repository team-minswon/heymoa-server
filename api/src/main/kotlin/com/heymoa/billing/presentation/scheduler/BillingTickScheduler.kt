package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.ExpireBillingSetupsService
import com.heymoa.billing.application.RecoverBillingTickService
import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_SWEEP_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 결제 worker 의 시계(contract.md 「worker」). 발급·승인을 실행하는 손은 이 셋뿐이다 — 조회·complete 재호출은 실행을 트리거하지 않는다.
 * 집행 공간이 없으면(운영 기본값) 집을 행이 없어 조용히 0건으로 끝난다. 간격은 `billing.tick.*`.
 */
@Component
class BillingTickScheduler(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val expireBillingSetupsService: ExpireBillingSetupsService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 tick 이어지면 유형이 바뀔 때만 적는다. 다음 tick 이 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastExecuteFailure: String? = null

    @Volatile
    private var lastRecoverFailure: String? = null

    @Volatile
    private var lastSweepFailure: String? = null

    @Volatile
    private var lastRenewFailure: String? = null

    @Scheduled(fixedDelayString = "\${billing.tick.execute-interval:PT5S}", scheduler = BILLING_EXECUTE_SCHEDULER)
    fun execute() {
        runCatching { runBillingTickService() }
            .onSuccess { lastExecuteFailure = null }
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
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRecoverFailure) log.warn("결제 복구 tick 실패: exception={}", type)
                lastRecoverFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.sweep-interval:PT1M}", scheduler = BILLING_SWEEP_SCHEDULER)
    fun sweep() {
        runCatching { expireBillingSetupsService() }
            .onSuccess { lastSweepFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastSweepFailure) log.warn("결제 카드 등록 만료 tick 실패: exception={}", type)
                lastSweepFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.renew-interval:PT1M}", scheduler = BILLING_RENEW_SCHEDULER)
    fun renew() {
        runCatching { runBillingRenewalTickService() }
            .onSuccess { lastRenewFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRenewFailure) log.warn("결제 갱신 tick 실패: exception={}", type)
                lastRenewFailure = type
            }
    }
}

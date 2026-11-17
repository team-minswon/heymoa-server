package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.CollectTransactionsService
import com.heymoa.billing.application.RunTransactionCollectionTickService
import com.heymoa.shared.infra.BILLING_COLLECT_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECONCILE_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class BillingCollectionScheduler(
    private val collectTransactionsService: CollectTransactionsService,
    private val runTransactionCollectionTickService: RunTransactionCollectionTickService,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(
        cron = "\${billing.collection.cron:0 0 4 * * *}",
        zone = "Asia/Seoul",
        scheduler = BILLING_COLLECT_SCHEDULER,
    )
    fun collect() {
        runCatching { collectTransactionsService() }
            .also { metrics.tick(BillingMetrics.TICK_COLLECT, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure { log.warn("거래 수집 실패: exception={}", it.javaClass.simpleName) }
    }

    @Scheduled(fixedDelayString = "\${billing.collection.apply-interval:PT1M}", scheduler = BILLING_RECONCILE_SCHEDULER)
    fun apply() {
        runCatching { runTransactionCollectionTickService() }
            .onSuccess { lastFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_APPLY, it.isSuccess) }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("거래 수집 tick 실패: exception={}", type)
                lastFailure = type
            }
    }
}

package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.CollectTransactionsService
import com.heymoa.billing.application.RunTransactionCollectionTickService
import com.heymoa.shared.infra.BILLING_COLLECT_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECONCILE_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 거래 대사의 시계(APP-1561). 수집은 `billing.collection.interval`(하루)마다 — 기동 뒤 첫 회는 `initial-delay` 뒤 — 최근 기간을 통째로 읽고,
 * 분류·적용은 `billing.collection.apply-interval` 마다 돈다. 집행 목록도 결제 행도 없으면(운영 기본값) 둘 다 존재 확인 한 번으로 끝난다.
 */
@Component
class BillingCollectionScheduler(
    private val collectTransactionsService: CollectTransactionsService,
    private val runTransactionCollectionTickService: RunTransactionCollectionTickService,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 tick 이어지면 유형이 바뀔 때만 적는다. 다음 tick 이 다시 보므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(
        fixedDelayString = "\${billing.collection.interval:P1D}",
        initialDelayString = "\${billing.collection.initial-delay:PT5M}",
        scheduler = BILLING_COLLECT_SCHEDULER,
    )
    fun collect() {
        // 다음 회차가 같은 기간을 처음부터 다시 읽는다
        runCatching { collectTransactionsService() }
            .also { metrics.tick(BillingMetrics.TICK_COLLECT, it.isSuccess) }
            .onFailure { log.warn("거래 수집 실패: exception={}", it.javaClass.simpleName) }
    }

    @Scheduled(fixedDelayString = "\${billing.collection.apply-interval:PT1M}", scheduler = BILLING_RECONCILE_SCHEDULER)
    fun apply() {
        runCatching { runTransactionCollectionTickService() }
            .onSuccess { lastFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_APPLY, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("거래 수집 tick 실패: exception={}", type)
                lastFailure = type
            }
    }
}

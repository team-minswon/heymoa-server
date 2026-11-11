package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.RunTransactionCollectionTickService
import com.heymoa.shared.infra.BILLING_COLLECT_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 거래 대사 수집의 시계(APP-1561). scan 은 내부 명령으로만 생기므로 평소에는 「할 일이 있나」 SQL 한 번으로 끝난다.
 * 간격은 `billing.collection.interval`.
 */
@Component
class BillingCollectionScheduler(private val runTransactionCollectionTickService: RunTransactionCollectionTickService) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 tick 이어지면 유형이 바뀔 때만 적는다. 다음 tick 이 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${billing.collection.interval:PT1M}", scheduler = BILLING_COLLECT_SCHEDULER)
    fun collect() {
        runCatching { runTransactionCollectionTickService() }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("거래 수집 tick 실패: exception={}", type)
                lastFailure = type
            }
    }
}

package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

@Service
class RunTransactionCollectionTickService(
    private val repository: TransactionCollectionRepository,
    private val classify: ClassifyRemoteTransactionsHandler,
    private val apply: ApplyRemoteTransactionsHandler,
    private val properties: BillingCollectionProperties,
    private val gate: BillingWorkerGate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "거래 수집 tick 은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        if (!repository.hasWork(clock.instant())) return 0
        val classified = classify.classifyReceived(properties.classifyBatchSize, clock)
        val applied = apply.applyDue(clock)
        if (classified + applied > 0) {
            log.info("거래 수집 tick 완료: classifiedCount={}, appliedCount={}", classified, applied)
        }
        return classified + applied
    }
}

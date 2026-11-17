package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.TransactionDays
import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate

@Service
class CollectTransactionsService(
    private val ports: List<BillingTransactionListPort>,
    private val repository: TransactionCollectionRepository,
    private val listGaps: CheckListGapsHandler,
    private val properties: BillingCollectionProperties,
    private val gate: BillingWorkerGate,
    private val metrics: BillingMetrics,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "거래 수집은 트랜잭션 밖에서 불러야 합니다" }
        if (!gate.isOpen()) return 0
        val days = TransactionDays.closed(clock.instant(), properties.days)
        expire(days.last())
        val outcomes = repository.findPaymentScopes().flatMap { scope ->
            val port = ports.firstOrNull { it.provider == scope.provider && it.merchantScope == scope }
            if (port == null) {
                val reason = if (ports.none { it.provider == scope.provider }) NO_LIST_PORT else SCOPE_MISMATCH
                log.warn("거래 수집 건너뜀: provider={}, mode={}, reason={}", scope.provider, scope.mode, reason)
                return@flatMap emptyList()
            }
            val results = days.map { collect(port, scope, it, clock) }
            runCatching {
                days.zip(results).forEach { (day, result) -> if (result.complete) listGaps.check(scope, day, clock) }
            }
                .onFailure {
                    log.warn(
                        "거래 목록 누락 확인 건너뜀: provider={}, mode={}, exception={}",
                        scope.provider,
                        scope.mode,
                        it.javaClass.simpleName,
                    )
                }
            results
        }
        if (outcomes.isNotEmpty() && outcomes.all { it.complete }) metrics.collectionSucceeded(clock.instant())
        return outcomes.sumOf { it.insertedCount }
    }

    private fun collect(
        port: BillingTransactionListPort,
        scope: ProviderScope,
        day: LocalDate,
        clock: Clock,
    ): DayOutcome {
        var result = port.listTransactions(scope, day)
        if (result.transactions.any { it.merchantId != null && it.merchantId != scope.merchantId }) {
            result = TransactionDayResult.Incomplete(SCOPE_MISMATCH)
        }
        val complete = result is TransactionDayResult.Complete
        val inserted = requireNotNull(
            transactionTemplate.execute {
                repository.stage(scope, result.transactions, clock.instant())
                    .also { repository.recordDay(scope, day, complete, clock.instant()) }
            },
        )
        metrics.collectionDay(if (complete) BillingMetrics.DAY_COMPLETE else BillingMetrics.DAY_INCOMPLETE)
        if (result is TransactionDayResult.Incomplete) {
            log.warn(
                "거래 수집 덜 읽음: provider={}, mode={}, day={}, reason={}, count={}, insertedCount={}",
                scope.provider,
                scope.mode,
                day,
                result.reason,
                result.transactions.size,
                inserted,
            )
        } else {
            log.info(
                "거래 수집 완료: provider={}, mode={}, day={}, count={}, insertedCount={}",
                scope.provider,
                scope.mode,
                day,
                result.transactions.size,
                inserted,
            )
        }
        return DayOutcome(inserted, complete)
    }

    private class DayOutcome(val insertedCount: Int, val complete: Boolean)

    private fun expire(oldest: LocalDate) {
        requireNotNull(transactionTemplate.execute { repository.dropDaysBefore(oldest) }).forEach { (scope, day) ->
            metrics.collectionDay(BillingMetrics.DAY_EXPIRED)
            log.error("거래 수집 날짜 놓침: provider={}, mode={}, day={}", scope.provider, scope.mode, day)
        }
    }

    private companion object {
        const val SCOPE_MISMATCH = "SCOPE_MISMATCH"
        const val NO_LIST_PORT = "NO_LIST_PORT"
    }
}

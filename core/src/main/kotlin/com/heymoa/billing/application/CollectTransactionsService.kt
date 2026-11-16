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

/**
 * 거래 수집(APP-1561, 날짜 단위는 APP-1585 D04 7번). 결제 행이 있는 상점마다 **어제부터 [BillingCollectionProperties.days] 일을 날마다
 * 통째로 읽어** staging 에 upsert 한다. 오늘은 읽지 않는다(닫히지 않은 날은 목록 순서가 읽는 중에 바뀐다). 분류·적용은
 * [RunTransactionCollectionTickService] 가 이어 간다.
 *
 * 날마다 결과를 「다 읽음 / 덜 읽음」으로 갈라 지표(`billing.collection.day.results`)와 로그에 낸다 — 덜 읽은 날도 읽은 데까지는 저장하고,
 * 다음 수집이 그날을 다시 읽는다(원격 키 UNIQUE 라 같은 거래는 한 번만 저장된다). 한 번도 다 읽지 못한 날이 읽는 창 밖으로 밀려나면 더 읽지 않고
 * `expired` 와 ERROR 로 알린다(그날의 거래는 사람이 PG 관리 화면과 맞춘다).
 *
 * 한 상점의 날을 모두 읽은 뒤 끝까지 읽은 날마다 반대 방향 대사([CheckListGapsHandler], APP-1658)를 부른다 — 우리 승인·환불인데 목록에
 * 짝이 없는 것을 단건 조회로 확인한다. 수집의 성공 시각에는 영향이 없다.
 *
 * 읽기(PG HTTP)는 TX 밖, 저장은 날마다 짧은 TX 다. 거래 목록 포트를 구현하지 않은 PG 나 자격증명이 다른 상점은 읽지 않고 WARN
 * `거래 수집 건너뜀` 으로 남긴다(APP-1626). 읽은 날이 하나도 없으면 성공 시각을 옮기지 않는다.
 * 인스턴스마다 같은 시각에 한 번씩 따로 읽어도 upsert 가 멱등이다. **트랜잭션 밖에서만 부른다.** 새로 저장한 거래 수를 돌려준다.
 */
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
        // 목록도 결제 행도 없으면 존재 확인 한 번으로 끝낸다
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
            // 반대 방향(APP-1658): 이번에 끝까지 읽은 날만 본다. 모든 날을 저장한 뒤라 날 경계에 걸친 거래도 짝을 찾는다
            runCatching {
                days.zip(results).forEach { (day, result) -> if (result.second) listGaps.check(scope, day, clock) }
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
        // 한 날 이상 읽고 모두 다 읽었을 때만 성공 시각을 옮긴다 — 덜 읽은 날이나 읽을 수 없는 상점만 이어지면 게이지가 낡아 경보가 난다
        // (contract.md 「배포 때 만들 Grafana 알림 규칙」). 빈 목록의 all 은 참이라 읽은 날이 없는 수집을 성공으로 세던 것을 막는다(APP-1626)
        if (outcomes.isNotEmpty() && outcomes.all { it.second }) metrics.collectionSucceeded(clock.instant())
        return outcomes.sumOf { it.first }
    }

    /** 새로 저장한 거래 수와 그날을 다 읽었는가. */
    private fun collect(
        port: BillingTransactionListPort,
        scope: ProviderScope,
        day: LocalDate,
        clock: Clock,
    ): Pair<Int, Boolean> {
        var result = port.listTransactions(scope, day)
        // 다른 상점의 거래를 이 상점 것으로 저장하지 않는다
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
        return inserted to complete
    }

    /** [oldest] 보다 앞선 날의 기록을 지운다. 한 번도 다 읽지 못한 날은 다시 읽지 않으니 알린다. */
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

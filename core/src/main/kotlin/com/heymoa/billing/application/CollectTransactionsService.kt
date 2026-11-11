package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.shared.infra.BillingCollectionProperties
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 거래 수집(APP-1561). 결제 행이 있는 상점마다 **최근 [BillingCollectionProperties.lookback] 의 거래 목록을 처음부터 끝까지 읽어** staging 에
 * upsert 한다. 분류·적용은 [RunTransactionCollectionTickService] 가 이어 간다. 대사는 마지막 안전망이라 하루 한 번이면 된다(간격은 스케줄러).
 *
 * 읽기(PG HTTP)는 TX 밖, 저장은 페이지마다 짧은 TX 다. 도중에 못 읽으면 그 상점의 이번 회차는 거기서 끝내고 WARN 한 줄 — 다음 회차가 같은
 * 기간을 처음부터 다시 읽는다(원격 키 UNIQUE 라 중복이 없다). 이어 읽기·진행 상태는 두지 않는다. 페이지 상한을 넘으면 멈추고 ERROR 한 줄.
 * 거래 목록 포트를 구현하지 않은 PG(지금 토스)나 자격증명이 다른 상점은 조용히 건너뛴다. 인스턴스마다 따로 읽어도 upsert 가 멱등이다.
 *
 * **트랜잭션 밖에서만 부른다.** 새로 저장한 거래 수를 돌려준다.
 */
@Service
class CollectTransactionsService(
    private val ports: List<BillingTransactionListPort>,
    private val repository: TransactionCollectionRepository,
    private val properties: BillingCollectionProperties,
    private val billing: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "거래 수집은 트랜잭션 밖에서 불러야 합니다" }
        // 목록이 비면 결제 기능이 꺼져 있다(운영 기본값). SQL 없이 끝낸다
        if (billing.enforcedWorkspaceIds.isEmpty()) return 0
        return repository.findPaymentScopes().sumOf { scope ->
            val port =
                ports.firstOrNull { it.provider == scope.provider && it.merchantScope == scope } ?: return@sumOf 0
            collect(port, scope, clock)
        }
    }

    private fun collect(port: BillingTransactionListPort, scope: ProviderScope, clock: Clock): Int {
        val end = clock.instant()
        val start = end - properties.lookback
        var cursor: String? = null
        var fetched = 0
        var inserted = 0
        repeat(properties.maxPages) { index ->
            val page = when (
                val result = port.listTransactions(
                    ListTransactionsRequest(scope, start, end, cursor, properties.pageLimit),
                )
            ) {
                is TransactionPageResult.Page -> result
                is TransactionPageResult.Rejected -> return stopped(scope, index, result.code, inserted)
                is TransactionPageResult.Unreadable -> return stopped(scope, index, result.reason.name, inserted)
            }
            val transactions = page.transactions
            // 다른 상점의 거래를 이 상점 것으로 저장하지 않는다
            if (transactions.any { it.merchantId != null && it.merchantId != scope.merchantId }) {
                return stopped(scope, index, SCOPE_MISMATCH, inserted)
            }
            inserted +=
                requireNotNull(transactionTemplate.execute { repository.stage(scope, transactions, clock.instant()) })
            fetched += transactions.size
            if (page.exhausted) {
                log.info(
                    "거래 수집 완료: provider={}, mode={}, pageCount={}, count={}, insertedCount={}",
                    scope.provider,
                    scope.mode,
                    index + 1,
                    fetched,
                    inserted,
                )
                return inserted
            }
            cursor = page.nextCursor ?: return stopped(scope, index, NO_CURSOR, inserted)
        }
        // 한 달 거래가 몇 페이지인 규모에서 닿지 않는 수다. 닿았으면 cursor 가 돌거나 거래가 크게 늘었다 — 사람이 본다
        log.error(
            "거래 수집 페이지 상한 도달: provider={}, mode={}, maxPages={}, count={}",
            scope.provider,
            scope.mode,
            properties.maxPages,
            fetched,
        )
        return inserted
    }

    private fun stopped(scope: ProviderScope, index: Int, reason: String, inserted: Int): Int {
        log.warn("거래 수집 중단: provider={}, mode={}, page={}, reason={}", scope.provider, scope.mode, index + 1, reason)
        return inserted
    }

    private companion object {
        const val SCOPE_MISMATCH = "SCOPE_MISMATCH"
        const val NO_CURSOR = "NO_CURSOR"
    }
}

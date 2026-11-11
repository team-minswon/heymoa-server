package com.heymoa.support.billing

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.ListTransactionsRequest
import com.heymoa.billing.application.TransactionPageResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 시험용 PG 거래 장부(APP-1561). fake PG 의 `GET /v1/transactions` 와 같은 계약이다 — `(occurredAt, remoteKey)` 오름차순, `[start, end)`,
 * `startingAfter` 다음부터 `limit` 건, 빈 배열만 끝, 없는 cursor 는 확정 거절. 장부에 늦게 끼워 넣은 기록([add])은 이미 지난 cursor 앞에 올 수 있다.
 * [nextResults] 대기열이 차 있으면 장부 대신 그 결과를 하나씩 돌려준다(못 읽음·조작한 페이지). [beforeList] 는 조회마다 먼저 돈다(붙들기).
 *
 * 조회는 **트랜잭션 밖에서만** 불려야 한다. 안에서 불리면 [verifyNoCallInTransaction] 이 실패한다.
 */
class ScriptedTransactionSource : BillingTransactionListPort {
    override val provider = BillingProvider.FAKE

    @Volatile
    override var merchantScope: ProviderScope? = ScriptedBillingProvider.SCOPE

    @Volatile
    override var requestContractVersion: String = CONTRACT_VERSION

    @Volatile
    var lookback: Duration? = null

    @Volatile
    var beforeList: (ListTransactionsRequest) -> Unit = {}

    val ledger = CopyOnWriteArrayList<RemoteTransaction>()
    val nextResults = ConcurrentLinkedQueue<TransactionPageResult>()
    val listRequests = AtomicInteger()
    private val callsInTransaction = CopyOnWriteArrayList<String>()

    override fun lookback(scope: ProviderScope): Duration? = lookback

    override fun listTransactions(request: ListTransactionsRequest): TransactionPageResult {
        if (TransactionSynchronizationManager.isActualTransactionActive()) callsInTransaction += "listTransactions"
        listRequests.incrementAndGet()
        beforeList(request)
        nextResults.poll()?.let { return it }
        val sorted = ledger.filter { it.occurredAt >= request.start && it.occurredAt < request.end }
            .sortedWith(compareBy({ it.occurredAt }, { it.remoteKey }))
        val from = request.startingAfter?.let { cursor ->
            val index = sorted.indexOfFirst { it.remoteKey == cursor }
            if (index < 0) {
                val known = ledger.firstOrNull { it.remoteKey == cursor } ?: return TransactionPageResult.Rejected(
                    "INVALID_STARTING_AFTER",
                )
                // 기간 밖의 cursor: 그 위치 뒤부터
                sorted.indexOfFirst { compareValuesBy(it, known, { t -> t.occurredAt }, { t -> t.remoteKey }) > 0 }
                    .let { if (it < 0) sorted.size else it }
            } else {
                index + 1
            }
        } ?: 0
        val page = sorted.drop(from).take(request.limit)
        return TransactionPageResult.Page(page, page.lastOrNull()?.remoteKey, page.isEmpty())
    }

    /** 장부에 거래를 더한다. 키는 시각 순서와 같게 정렬되도록 [key] 를 준다. */
    fun add(
        key: String,
        at: Instant,
        status: String = "DONE",
        amount: Long = 9_900,
        paymentKey: String? = "pay-$key",
        orderId: String? = "order-$key",
        currency: String = "KRW",
    ): RemoteTransaction =
        RemoteTransaction(key, paymentKey, orderId, status, amount, currency, at.truncatedTo(ChronoUnit.MILLIS)).also {
            ledger += it
        }

    fun verifyNoCallInTransaction() {
        check(callsInTransaction.isEmpty()) { "거래 조회를 트랜잭션 안에서 불렀습니다: ${callsInTransaction.toList()}" }
    }

    fun reset() {
        merchantScope = ScriptedBillingProvider.SCOPE
        requestContractVersion = CONTRACT_VERSION
        lookback = null
        beforeList = {}
        ledger.clear()
        nextResults.clear()
        listRequests.set(0)
        callsInTransaction.clear()
    }

    companion object {
        const val CONTRACT_VERSION = "fake-transactions-v1"
    }
}

/** 공유 컨텍스트에 한 벌만 올린다([com.heymoa.support.AbstractIntegrationTest] 의 `@Import`). */
@TestConfiguration
class BillingCollectionTestConfig {
    @Bean
    fun scriptedTransactionSource(): ScriptedTransactionSource = ScriptedTransactionSource()
}

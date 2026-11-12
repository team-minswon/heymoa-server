package com.heymoa.support.billing

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.TransactionDays
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.support.fixture.BillingFixtures
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 시험용 PG 거래 장부(APP-1561, 날짜 단위는 APP-1585). 포트와 같은 계약이다 — 한국 날짜 하나를 물으면 그날 거래 전부를 **최신순**으로 준다
 * (페이지는 어댑터 안의 일이라 여기엔 없다, `FakePgTransactionListerIT`). [nextResults] 에 그날의 결과가 있으면 장부 대신 한 번 그것을 준다(덜 읽음·
 * 조작한 결과). [beforeList] 는 조회마다 먼저 돈다.
 *
 * 조회는 **트랜잭션 밖에서만** 불려야 한다. 안에서 불리면 [verifyNoCallInTransaction] 이 실패한다.
 */
class ScriptedTransactionSource : BillingTransactionListPort {
    override val provider = BillingProvider.FAKE

    @Volatile
    override var merchantScope: ProviderScope? = ScriptedBillingProvider.SCOPE

    @Volatile
    var beforeList: (LocalDate) -> Unit = {}

    val ledger = CopyOnWriteArrayList<RemoteTransaction>()
    val nextResults = ConcurrentHashMap<LocalDate, TransactionDayResult>()
    val listedDays = CopyOnWriteArrayList<LocalDate>()
    val listRequests = AtomicInteger()
    private val callsInTransaction = CopyOnWriteArrayList<String>()

    override fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult {
        if (TransactionSynchronizationManager.isActualTransactionActive()) callsInTransaction += "listTransactions"
        listRequests.incrementAndGet()
        listedDays += day
        beforeList(day)
        nextResults.remove(day)?.let { return it }
        return TransactionDayResult.Complete(
            ledger.filter { TransactionDays.of(it.occurredAt) == day }
                .sortedWith(compareByDescending<RemoteTransaction> { it.occurredAt }.thenByDescending { it.remoteKey }),
        )
    }

    /** 장부에 거래를 더한다. 수집은 오늘을 읽지 않으니 읽히게 하려면 [closedDay] 같은 닫힌 날의 시각을 준다. */
    fun add(
        key: String,
        at: Instant,
        status: String = "DONE",
        amount: Long = BillingFixtures.PLAN.amountKrw,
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
        beforeList = {}
        ledger.clear()
        nextResults.clear()
        listedDays.clear()
        listRequests.set(0)
        callsInTransaction.clear()
    }

    companion object {
        /** 수집이 읽는 닫힌 날(어제나 그제, 한국 날짜)의 시각. 몇 분을 더해도 오늘로 넘어가지 않는다. */
        fun closedDay(): Instant = Instant.now() - Duration.ofHours(25)
    }
}

/** 공유 컨텍스트에 한 벌만 올린다([com.heymoa.support.AbstractIntegrationTest] 의 `@Import`). */
@TestConfiguration
class BillingCollectionTestConfig {
    @Bean
    fun scriptedTransactionSource(): ScriptedTransactionSource = ScriptedTransactionSource()
}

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
        fun closedDay(): Instant = Instant.now() - Duration.ofHours(25)
    }
}

@TestConfiguration
class BillingCollectionTestConfig {
    @Bean
    fun scriptedTransactionSource(): ScriptedTransactionSource = ScriptedTransactionSource()
}

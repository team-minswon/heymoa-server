package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.shared.domain.BillingProvider
import java.time.LocalDate

/** 닫힌 날짜 하나의 거래 전부를 줍니다. 어떤 TX·행 잠금 안에서도 부르지 않고, 다 못 읽으면 던지지 않고 [TransactionDayResult.Incomplete] 를 줍니다. */
interface BillingTransactionListPort {
    val provider: BillingProvider

    /** null 이면 수집하지 않습니다. */
    val merchantScope: ProviderScope?

    fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult
}

sealed interface TransactionDayResult {
    val transactions: List<RemoteTransaction>

    data class Complete(override val transactions: List<RemoteTransaction>) : TransactionDayResult

    data class Incomplete(val reason: String, override val transactions: List<RemoteTransaction> = emptyList()) :
        TransactionDayResult
}

package com.heymoa.billing.application

import com.heymoa.billing.domain.ListGapKind
import com.heymoa.billing.domain.ListGapOutcome
import com.heymoa.billing.domain.ListGapReason
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import java.time.Instant
import java.time.LocalDate

interface TransactionCollectionRepository {
    fun findPaymentScopes(): List<ProviderScope>

    fun hasWork(now: Instant): Boolean

    fun stage(scope: ProviderScope, transactions: List<RemoteTransaction>, now: Instant): Int

    fun recordDay(scope: ProviderScope, day: LocalDate, complete: Boolean, now: Instant)

    fun dropDaysBefore(oldest: LocalDate): List<Pair<ProviderScope, LocalDate>>

    fun findReceivedIds(limit: Int): List<String>

    fun lockReceived(id: String): StagedTransaction?

    fun classify(id: String, classification: Classification, now: Instant)

    fun findAttemptIdByPaymentKey(scope: ProviderScope, paymentKey: String): String?

    fun findAttemptIdByOrderId(scope: ProviderScope, orderId: String): String?

    fun existsContradictionFor(attemptId: String): Boolean

    fun findListGapCandidates(scope: ProviderScope, day: LocalDate, notAfter: Instant): List<ListGapCandidate>

    fun recordListGapCheck(
        candidate: ListGapCandidate,
        day: LocalDate,
        outcome: ListGapOutcome,
        reason: ListGapReason?,
        now: Instant,
    ): Boolean

    fun claimApplicable(now: Instant, leaseUntil: Instant, limit: Int): List<ApplyClaim>

    fun lockApplying(id: String, claimGeneration: Long): Boolean

    fun finishApply(id: String, outcome: ApplyOutcome, now: Instant)
}

data class ApplyClaim(
    val id: String,
    val scope: ProviderScope,
    val transaction: RemoteTransaction,
    val reason: RemoteTransactionReason,
    val attempt: AttemptLink,
    val refundId: String?,
    val claimGeneration: Long,
)

data class ApplyOutcome(
    val status: RemoteTransactionStatus,
    val code: RemoteApplyCode? = null,
    val nextApplyAt: Instant? = null,
)

data class StagedTransaction(
    val id: String,
    val scope: ProviderScope,
    val transaction: RemoteTransaction,
    val conflictingFingerprint: String?,
)

data class Classification(
    val status: RemoteTransactionStatus,
    val reason: RemoteTransactionReason?,
    val attempt: AttemptLink? = null,
    val refundId: String? = null,
)

data class AttemptLink(val attemptId: String, val subscriptionId: String, val contractId: String)

data class ListGapCandidate(val kind: ListGapKind, val id: String)

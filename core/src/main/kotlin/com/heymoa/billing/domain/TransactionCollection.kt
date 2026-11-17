package com.heymoa.billing.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

enum class RemoteTransactionStatus {
    RECEIVED,

    MATCHED,

    PENDING_APPLY,

    APPLYING,

    APPLIED,

    QUARANTINED,
}

enum class RemoteApplyCode {
    EFFECT_APPLIED,

    ALREADY_SETTLED,

    LOOKUP_MISMATCH,

    LOOKUP_EXHAUSTED,

    APPLY_CONTRADICTION,
}

enum class RemoteTransactionReason {
    UNKNOWN_APPROVAL,
    UNKNOWN_CANCEL,
    UNMATCHED,
    KEY_MISMATCH,
    AMOUNT_MISMATCH,
    CURRENCY_MISMATCH,
    PARTIAL_CANCEL,
    UNSUPPORTED_STATUS,
    FINGERPRINT_CONFLICT,
}

enum class ListGapKind {
    ATTEMPT,
    REFUND,
}

enum class ListGapOutcome {
    FOUND,

    QUARANTINED,
}

enum class ListGapReason {
    LOOKUP_NOT_FOUND,

    LOOKUP_REJECTED,

    KEY_MISMATCH,

    AMOUNT_MISMATCH,

    CANCELED,
}

object TransactionDays {
    fun of(at: Instant): LocalDate = LocalDate.ofInstant(at, SERVICE_ZONE)

    fun closed(now: Instant, count: Int): List<LocalDate> = (1..count).map { of(now).minusDays(it.toLong()) }
}

data class RemoteTransaction(
    val remoteKey: String,
    val paymentKey: String?,
    val orderId: String?,
    val status: String,
    val amount: Long,
    val currency: String,
    val occurredAt: Instant,
    val merchantId: String? = null,
) {
    fun financialFingerprint(): String =
        sha256Hex(listOf(paymentKey, orderId, status, amount, currency, occurredAt).joinToString("|"))
}

internal fun sha256Hex(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

package com.heymoa.billing.domain

import java.time.Instant

class BillingCommand private constructor(
    val id: String?,
    val subscriptionId: String,
    val actorUserId: String,
    val operation: BillingOperation,
    val requestKey: String,
    val requestFingerprint: ByteArray,
    val resultId: String,
    val createdAt: Instant?,
) {
    init {
        require(requestKey.length in 1..MAX_REQUEST_KEY_LENGTH) { "requestKey 는 1..$MAX_REQUEST_KEY_LENGTH 자입니다" }
    }

    fun matches(fingerprint: ByteArray): Boolean = requestFingerprint.contentEquals(fingerprint)

    companion object {
        const val MAX_REQUEST_KEY_LENGTH = 100

        fun record(
            subscriptionId: String,
            actorUserId: String,
            operation: BillingOperation,
            requestKey: String,
            requestFingerprint: ByteArray,
            resultId: String,
        ): BillingCommand =
            BillingCommand(null, subscriptionId, actorUserId, operation, requestKey, requestFingerprint, resultId, null)

        fun restore(
            id: String,
            subscriptionId: String,
            actorUserId: String,
            operation: BillingOperation,
            requestKey: String,
            requestFingerprint: ByteArray,
            resultId: String,
            createdAt: Instant,
        ): BillingCommand = BillingCommand(
            id,
            subscriptionId,
            actorUserId,
            operation,
            requestKey,
            requestFingerprint,
            resultId,
            createdAt,
        )
    }
}

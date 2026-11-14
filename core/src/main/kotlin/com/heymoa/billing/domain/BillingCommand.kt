package com.heymoa.billing.domain

import java.time.Instant

/**
 * 명령 멱등 기록(`billing_commands`). (행위자, root, 업무, requestKey) 가 유일하다. 같은 키·같은 본문이면 같은 결과 id 를 돌려주고,
 * 같은 키·다른 본문([matches] 가 false)이면 409 `REQUEST_KEY_CONFLICT` 다. 응답을 재사용하기 전에 현재 권한을 다시 본다.
 * 명령 TX 가 결과와 함께 한 번에 남기므로 「진행 중」 기록이 없다.
 */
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
        /** DB `request_key VARCHAR(100)` 과 같다. 요청 DTO 가 같은 상한으로 먼저 거른다. */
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

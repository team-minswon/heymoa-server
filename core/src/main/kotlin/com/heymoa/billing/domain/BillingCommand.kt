package com.heymoa.billing.domain

import java.time.Instant

/**
 * 명령 멱등 기록(`billing_commands`). (행위자, root, 업무, requestKey) 가 유일하다. 같은 키·같은 본문이면 같은 결과를 돌려주고,
 * 같은 키·다른 본문([matches] 가 false)이면 409 `REQUEST_KEY_CONFLICT` 다. 응답을 재사용하기 전에 현재 권한을 다시 본다.
 * 저장 결과에는 민감 query·PG 키를 넣지 않는다.
 */
class BillingCommand private constructor(
    val id: String?,
    val subscriptionId: String,
    val actorUserId: String,
    val operation: BillingOperation,
    val requestKey: String,
    val requestFingerprint: ByteArray,
    status: BillingCommandStatus,
    resultKind: String?,
    resultId: String?,
    responseSnapshot: Map<String, Any?>?,
    completedAt: Instant?,
    val createdAt: Instant?,
) {
    var status: BillingCommandStatus = status
        private set
    var resultKind: String? = resultKind
        private set
    var resultId: String? = resultId
        private set
    var responseSnapshot: Map<String, Any?>? = responseSnapshot
        private set
    var completedAt: Instant? = completedAt
        private set

    init {
        require(requestKey.length in 1..MAX_REQUEST_KEY_LENGTH) { "requestKey 는 1..$MAX_REQUEST_KEY_LENGTH 자입니다" }
        require((status == BillingCommandStatus.COMPLETED) == (completedAt != null))
    }

    fun matches(fingerprint: ByteArray): Boolean = requestFingerprint.contentEquals(fingerprint)

    fun complete(resultKind: String, resultId: String?, responseSnapshot: Map<String, Any?>, at: Instant) {
        check(status == BillingCommandStatus.PROCESSING) { "이미 끝난 명령입니다: commandId=$id" }
        status = BillingCommandStatus.COMPLETED
        this.resultKind = resultKind
        this.resultId = resultId
        this.responseSnapshot = responseSnapshot
        completedAt = at
    }

    companion object {
        /** DB `request_key VARCHAR(100)` 과 같다. 요청 DTO 가 같은 상한으로 먼저 거른다. */
        const val MAX_REQUEST_KEY_LENGTH = 100

        fun start(
            subscriptionId: String,
            actorUserId: String,
            operation: BillingOperation,
            requestKey: String,
            requestFingerprint: ByteArray,
        ): BillingCommand = BillingCommand(
            null, subscriptionId, actorUserId, operation, requestKey, requestFingerprint,
            BillingCommandStatus.PROCESSING, null, null, null, null, null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            actorUserId: String,
            operation: BillingOperation,
            requestKey: String,
            requestFingerprint: ByteArray,
            status: BillingCommandStatus,
            resultKind: String?,
            resultId: String?,
            responseSnapshot: Map<String, Any?>?,
            completedAt: Instant?,
            createdAt: Instant,
        ): BillingCommand = BillingCommand(
            id, subscriptionId, actorUserId, operation, requestKey, requestFingerprint, status, resultKind, resultId,
            responseSnapshot, completedAt, createdAt,
        )
    }
}

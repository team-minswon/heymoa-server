package com.heymoa.billing.domain

import java.time.Instant

/**
 * 카드 등록 한 건(`billing_setups`). root 당 진행 중(CREATED·AUTHORIZED·ISSUING·ISSUE_UNKNOWN) 하나다.
 *
 * 콜백이 준 authKey 는 암호문으로만 둔다. 발급 요청은 attempt 와 같은 「claim → HTTP → 결과」로 나뉘고, ISSUING 이후는 TTL 로 닫지 않는다.
 * 동의한 상품 조건은 [plan] 에 굳혀 둔다.
 */
class Setup private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val actorUserId: String,
    val purpose: SetupPurpose,
    /** 콜백 state 의 keyed digest. 원문은 브라우저에만 간다. */
    val stateDigest: ByteArray,
    val providerCustomerKey: String?,
    val expiresAt: Instant,
    val chargeGenerationSnapshot: Long,
    val requestContractVersion: String,
    val plan: PlanSnapshot,
    purchaseCycleId: String?,
    status: SetupStatus,
    callbackFingerprint: ByteArray?,
    authKeyCiphertext: ByteArray?,
    authKeyRetainUntil: Instant?,
    issueIdempotencyKey: String?,
    firstDispatchedAt: Instant?,
    mutationRetryDeadline: Instant?,
    issuedMethodId: String?,
    issuedAt: Instant?,
    claimGeneration: Long,
    leaseUntil: Instant?,
    nextAttemptAt: Instant?,
    failureCode: String?,
    val createdAt: Instant?,
) {
    var purchaseCycleId: String? = purchaseCycleId
        private set
    var status: SetupStatus = status
        private set
    var callbackFingerprint: ByteArray? = callbackFingerprint
        private set
    var authKeyCiphertext: ByteArray? = authKeyCiphertext
        private set
    var authKeyRetainUntil: Instant? = authKeyRetainUntil
        private set
    var issueIdempotencyKey: String? = issueIdempotencyKey
        private set
    var firstDispatchedAt: Instant? = firstDispatchedAt
        private set
    var mutationRetryDeadline: Instant? = mutationRetryDeadline
        private set
    var issuedMethodId: String? = issuedMethodId
        private set
    var issuedAt: Instant? = issuedAt
        private set
    var claimGeneration: Long = claimGeneration
        private set
    var leaseUntil: Instant? = leaseUntil
        private set
    var nextAttemptAt: Instant? = nextAttemptAt
        private set

    /** 실패 callback·발급 거절의 정제된 코드. PG 원문 메시지는 두지 않는다. */
    var failureCode: String? = failureCode
        private set

    init {
        require(purpose != SetupPurpose.REPLACE || purchaseCycleId == null) { "카드 교체 등록은 cycle 을 잇지 않습니다" }
        require(status != SetupStatus.ISSUED || (issuedMethodId != null && issuedAt != null)) { "ISSUED 는 수단이 있어야 합니다" }
    }

    /** PG 인증 콜백을 받았다. 같은 setup 의 콜백을 다른 결과로 덮지 않으므로 CREATED 에서만 온다. */
    fun authorize(authKeyCiphertext: ByteArray?, retainUntil: Instant?, callbackFingerprint: ByteArray) {
        moveTo(SetupStatus.AUTHORIZED)
        this.authKeyCiphertext = authKeyCiphertext
        authKeyRetainUntil = retainUntil
        this.callbackFingerprint = callbackFingerprint
    }

    /** complete 명령. 발급 대기열에 올린다. 구매 등록이면 이때 같은 root·계약의 cycle 을 한 번 잇는다. */
    fun requestIssue(purchaseCycleId: String?, runAt: Instant) {
        require((purpose == SetupPurpose.PURCHASE) == (purchaseCycleId != null)) { "구매 등록만 cycle 을 잇습니다" }
        moveTo(SetupStatus.ISSUING)
        this.purchaseCycleId = purchaseCycleId
        nextAttemptAt = runAt
    }

    /** 발급 작업자가 집는다. 상태는 그대로이고(ISSUE_UNKNOWN → ISSUING 전이는 없다) 세대와 리스만 바뀐다. */
    fun claim(leaseUntil: Instant) {
        check(status == SetupStatus.ISSUING || status == SetupStatus.ISSUE_UNKNOWN) {
            "발급 대상이 아닌 등록을 집을 수 없습니다: status=$status, setupId=$id"
        }
        claimGeneration++
        this.leaseUntil = leaseUntil
    }

    /** 첫 발급 요청을 보내기 직전에 부른다. 재전송이면 처음 값을 그대로 둔다. */
    fun recordDispatch(at: Instant, idempotencyKey: String?, retryDeadline: Instant?) {
        check(status == SetupStatus.ISSUING || status == SetupStatus.ISSUE_UNKNOWN) { "발급 중이 아닌 등록입니다: $status" }
        if (firstDispatchedAt != null) return
        firstDispatchedAt = at
        issueIdempotencyKey = idempotencyKey
        mutationRetryDeadline = retryDeadline
    }

    fun issued(methodId: String, at: Instant) {
        moveTo(SetupStatus.ISSUED)
        issuedMethodId = methodId
        issuedAt = at
        authKeyCiphertext = null
        release()
    }

    fun issueUnknown(nextCheckAt: Instant) {
        if (status != SetupStatus.ISSUE_UNKNOWN) moveTo(SetupStatus.ISSUE_UNKNOWN)
        nextAttemptAt = nextCheckAt
        leaseUntil = null
    }

    fun issueRejected(code: String) {
        moveTo(SetupStatus.ISSUE_REJECTED)
        failureCode = code
        authKeyCiphertext = null
        release()
    }

    /** 키를 확보하지 못한 채 재전송 기한이 지났다. 원격 고아 가능성을 남겨 둔다. */
    fun unrecoverable() {
        moveTo(SetupStatus.ISSUE_UNRECOVERABLE)
        release()
    }

    /** 사용자 취소·실패 콜백·담당자 이탈. 시작 전([SetupStatus.closableBeforeStart])일 때만 부른다. */
    fun cancel(code: String) {
        closeBeforeStart(SetupStatus.CANCELED)
        failureCode = code
    }

    /** 발급 요청을 한 번도 보내지 않은 ISSUING 을 닫는다(보내기 전에 청구가 중단됐다). PG 에 남은 것이 없어 원격 고아가 없다. */
    fun cancelUndispatched(code: String) {
        check(status == SetupStatus.ISSUING && firstDispatchedAt == null) {
            "보낸 적 있는 발급은 취소로 닫을 수 없습니다: status=$status, setupId=$id"
        }
        closeBeforeStart(SetupStatus.CANCELED)
        failureCode = code
    }

    /** 만료 sweep. 시작 전일 때만 부른다. */
    fun expire() = closeBeforeStart(SetupStatus.EXPIRED)

    private fun closeBeforeStart(next: SetupStatus) {
        moveTo(next)
        authKeyCiphertext = null
        release()
    }

    private fun release() {
        leaseUntil = null
        nextAttemptAt = null
    }

    private fun moveTo(next: SetupStatus) {
        check(status.canTransitionTo(next)) { "등록 상태 전이가 허용되지 않습니다: $status -> $next, setupId=$id" }
        status = next
    }

    companion object {
        fun create(
            contract: Contract,
            actorUserId: String,
            purpose: SetupPurpose,
            stateDigest: ByteArray,
            providerCustomerKey: String?,
            expiresAt: Instant,
            chargeGeneration: Long,
            requestContractVersion: String,
            plan: PlanSnapshot,
        ): Setup = Setup(
            id = null,
            subscriptionId = contract.subscriptionId,
            contractId = requireNotNull(contract.id) { "저장되지 않은 계약입니다" },
            actorUserId = actorUserId,
            purpose = purpose,
            stateDigest = stateDigest,
            providerCustomerKey = providerCustomerKey,
            expiresAt = expiresAt,
            chargeGenerationSnapshot = chargeGeneration,
            requestContractVersion = requestContractVersion,
            plan = plan,
            purchaseCycleId = null,
            status = SetupStatus.CREATED,
            callbackFingerprint = null,
            authKeyCiphertext = null,
            authKeyRetainUntil = null,
            issueIdempotencyKey = null,
            firstDispatchedAt = null,
            mutationRetryDeadline = null,
            issuedMethodId = null,
            issuedAt = null,
            claimGeneration = 0,
            leaseUntil = null,
            nextAttemptAt = null,
            failureCode = null,
            createdAt = null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            contractId: String,
            actorUserId: String,
            purpose: SetupPurpose,
            stateDigest: ByteArray,
            providerCustomerKey: String?,
            expiresAt: Instant,
            chargeGenerationSnapshot: Long,
            requestContractVersion: String,
            plan: PlanSnapshot,
            purchaseCycleId: String?,
            status: SetupStatus,
            callbackFingerprint: ByteArray?,
            authKeyCiphertext: ByteArray?,
            authKeyRetainUntil: Instant?,
            issueIdempotencyKey: String?,
            firstDispatchedAt: Instant?,
            mutationRetryDeadline: Instant?,
            issuedMethodId: String?,
            issuedAt: Instant?,
            claimGeneration: Long,
            leaseUntil: Instant?,
            nextAttemptAt: Instant?,
            failureCode: String?,
            createdAt: Instant,
        ): Setup = Setup(
            id, subscriptionId, contractId, actorUserId, purpose, stateDigest, providerCustomerKey, expiresAt,
            chargeGenerationSnapshot, requestContractVersion, plan, purchaseCycleId, status, callbackFingerprint,
            authKeyCiphertext, authKeyRetainUntil, issueIdempotencyKey, firstDispatchedAt, mutationRetryDeadline,
            issuedMethodId, issuedAt, claimGeneration, leaseUntil, nextAttemptAt, failureCode, createdAt,
        )
    }
}

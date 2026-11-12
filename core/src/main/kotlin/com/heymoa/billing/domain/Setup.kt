package com.heymoa.billing.domain

import java.time.Instant

/**
 * 카드 등록 한 건(`billing_setups`). root 당 진행 중(CREATED·AUTHORIZED·ISSUING·ISSUE_UNKNOWN) 하나다.
 *
 * 브라우저가 PG 에서 돌아오며 가져온 빌링키는 확인 전이라 암호문으로만 둔다([returnedKeyCiphertext]). 확인(D04 5번, PG 조회)은 attempt 와
 * 같은 「claim → HTTP → 결과」로 나뉘고 읽기라 몇 번이든 다시 한다. 상태 이름의 「발급(ISSUE)」은 이 확인이다. ISSUING 이후는 TTL 로
 * 닫지 않는다. 동의한 상품 조건은 [plan] 에 굳혀 둔다.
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
    val plan: PlanSnapshot,
    purchaseCycleId: String?,
    status: SetupStatus,
    callbackFingerprint: ByteArray?,
    returnedKeyCiphertext: ByteArray?,
    firstDispatchedAt: Instant?,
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

    /** 브라우저가 가져온 빌링키의 암호문. 확정·거절·종결되면 지운다(확정된 키는 수단이 갖는다). */
    var returnedKeyCiphertext: ByteArray? = returnedKeyCiphertext
        private set
    var firstDispatchedAt: Instant? = firstDispatchedAt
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

    /**
     * PG 등록 복귀를 받았다. 같은 setup 의 복귀를 다른 결과로 덮지 않으므로 CREATED 에서만 온다. [callbackFingerprint] 는 가져온 빌링키의
     * keyed 지문이라 수단의 지문과 같은 값이다 — 키 삭제 worker 가 확인 중인 등록이 그 키를 가리키는지 본다.
     */
    fun authorize(returnedKeyCiphertext: ByteArray, callbackFingerprint: ByteArray) {
        moveTo(SetupStatus.AUTHORIZED)
        this.returnedKeyCiphertext = returnedKeyCiphertext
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

    /** 첫 확인 요청을 보내기 직전에 부른다. 다시 확인하면 처음 값을 그대로 둔다. */
    fun recordDispatch(at: Instant) {
        check(status == SetupStatus.ISSUING || status == SetupStatus.ISSUE_UNKNOWN) { "발급 중이 아닌 등록입니다: $status" }
        if (firstDispatchedAt == null) firstDispatchedAt = at
    }

    fun issued(methodId: String, at: Instant) {
        moveTo(SetupStatus.ISSUED)
        issuedMethodId = methodId
        issuedAt = at
        returnedKeyCiphertext = null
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
        returnedKeyCiphertext = null
        release()
    }

    /** 확인을 복구 한도까지 하고도 결과를 모른다. 사람이 PG 화면에서 그 키를 본다(수동 확인). 종결 상태라 가져온 키는 더 쓰지 않는다. */
    fun unrecoverable() {
        moveTo(SetupStatus.ISSUE_UNRECOVERABLE)
        returnedKeyCiphertext = null
        release()
    }

    /** 사용자 취소·실패 콜백·담당자 이탈. 시작 전([SetupStatus.closableBeforeStart])일 때만 부른다. */
    fun cancel(code: String) {
        closeBeforeStart(SetupStatus.CANCELED)
        failureCode = code
    }

    /** 확인을 한 번도 보내지 않은 ISSUING 을 닫는다(보내기 전에 청구가 중단됐다). */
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
        returnedKeyCiphertext = null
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
            plan = plan,
            purchaseCycleId = null,
            status = SetupStatus.CREATED,
            callbackFingerprint = null,
            returnedKeyCiphertext = null,
            firstDispatchedAt = null,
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
            plan: PlanSnapshot,
            purchaseCycleId: String?,
            status: SetupStatus,
            callbackFingerprint: ByteArray?,
            returnedKeyCiphertext: ByteArray?,
            firstDispatchedAt: Instant?,
            issuedMethodId: String?,
            issuedAt: Instant?,
            claimGeneration: Long,
            leaseUntil: Instant?,
            nextAttemptAt: Instant?,
            failureCode: String?,
            createdAt: Instant,
        ): Setup = Setup(
            id, subscriptionId, contractId, actorUserId, purpose, stateDigest, providerCustomerKey, expiresAt,
            chargeGenerationSnapshot, plan, purchaseCycleId, status, callbackFingerprint,
            returnedKeyCiphertext, firstDispatchedAt,
            issuedMethodId, issuedAt, claimGeneration, leaseUntil, nextAttemptAt, failureCode, createdAt,
        )
    }
}

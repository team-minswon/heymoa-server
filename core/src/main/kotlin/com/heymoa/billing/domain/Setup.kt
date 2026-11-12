package com.heymoa.billing.domain

import java.time.Instant

/**
 * 카드 등록 한 건(`billing_setups`). root 당 진행 중(CREATED·ISSUING) 하나다.
 *
 * 카드 정보는 등록을 연 사람이 제출하고(요청 스레드), 서버가 PG 에 빌키 발급을 보낸다. **카드 정보는 이 모델에도 표에도 없다.** 제출 하나가
 * CREATED → ISSUING 으로 선점한 뒤 TX 밖에서 발급을 부르고 결과를 반영한다. 응답을 잃으면 다시 보내지 않고 ISSUE_UNKNOWN 으로 닫는다.
 * [leaseUntil] 은 선점한 요청이 결과를 반영하지 못하고 죽었을 때 복구 tick 이 ISSUING 을 ISSUE_UNKNOWN 으로 닫는 기준이다. 동의한 상품 조건은
 * [plan] 에 굳혀 둔다.
 */
class Setup private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val actorUserId: String,
    val purpose: SetupPurpose,
    val providerCustomerKey: String?,
    val expiresAt: Instant,
    val chargeGenerationSnapshot: Long,
    val plan: PlanSnapshot,
    purchaseCycleId: String?,
    status: SetupStatus,
    issuedMethodId: String?,
    issuedAt: Instant?,
    leaseUntil: Instant?,
    failureCode: String?,
    val createdAt: Instant?,
) {
    var purchaseCycleId: String? = purchaseCycleId
        private set
    var status: SetupStatus = status
        private set
    var issuedMethodId: String? = issuedMethodId
        private set
    var issuedAt: Instant? = issuedAt
        private set
    var leaseUntil: Instant? = leaseUntil
        private set

    /** 발급 거절·취소의 정제된 코드. PG 원문 메시지는 두지 않는다. */
    var failureCode: String? = failureCode
        private set

    init {
        require(purpose != SetupPurpose.REPLACE || purchaseCycleId == null) { "카드 교체 등록은 cycle 을 잇지 않습니다" }
        require(status != SetupStatus.ISSUED || (issuedMethodId != null && issuedAt != null)) { "ISSUED 는 수단이 있어야 합니다" }
    }

    /** 카드 제출 하나가 발급을 선점한다. 구매 등록이면 이때 같은 root·계약의 cycle 을 한 번 잇는다. */
    fun startIssue(purchaseCycleId: String?, leaseUntil: Instant) {
        require((purpose == SetupPurpose.PURCHASE) == (purchaseCycleId != null)) { "구매 등록만 cycle 을 잇습니다" }
        moveTo(SetupStatus.ISSUING)
        this.purchaseCycleId = purchaseCycleId
        this.leaseUntil = leaseUntil
    }

    fun issued(methodId: String, at: Instant) {
        moveTo(SetupStatus.ISSUED)
        issuedMethodId = methodId
        issuedAt = at
        leaseUntil = null
    }

    fun issueRejected(code: String) {
        moveTo(SetupStatus.ISSUE_REJECTED)
        failureCode = code
        leaseUntil = null
    }

    /** 발급 응답을 잃었다(또는 선점한 요청이 죽었다). 닫는다 — 다시 보낼 카드 정보가 없다. */
    fun issueUnknown() {
        moveTo(SetupStatus.ISSUE_UNKNOWN)
        leaseUntil = null
    }

    /** 사용자 취소·청구 중단. 시작 전([SetupStatus.closableBeforeStart])일 때만 부른다. */
    fun cancel(code: String) {
        moveTo(SetupStatus.CANCELED)
        failureCode = code
    }

    /** 만료 sweep. 시작 전일 때만 부른다. */
    fun expire() = moveTo(SetupStatus.EXPIRED)

    private fun moveTo(next: SetupStatus) {
        check(status.canTransitionTo(next)) { "등록 상태 전이가 허용되지 않습니다: $status -> $next, setupId=$id" }
        status = next
    }

    companion object {
        fun create(
            contract: Contract,
            actorUserId: String,
            purpose: SetupPurpose,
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
            providerCustomerKey = providerCustomerKey,
            expiresAt = expiresAt,
            chargeGenerationSnapshot = chargeGeneration,
            plan = plan,
            purchaseCycleId = null,
            status = SetupStatus.CREATED,
            issuedMethodId = null,
            issuedAt = null,
            leaseUntil = null,
            failureCode = null,
            createdAt = null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            contractId: String,
            actorUserId: String,
            purpose: SetupPurpose,
            providerCustomerKey: String?,
            expiresAt: Instant,
            chargeGenerationSnapshot: Long,
            plan: PlanSnapshot,
            purchaseCycleId: String?,
            status: SetupStatus,
            issuedMethodId: String?,
            issuedAt: Instant?,
            leaseUntil: Instant?,
            failureCode: String?,
            createdAt: Instant,
        ): Setup = Setup(
            id, subscriptionId, contractId, actorUserId, purpose, providerCustomerKey, expiresAt,
            chargeGenerationSnapshot, plan, purchaseCycleId, status, issuedMethodId, issuedAt, leaseUntil, failureCode,
            createdAt,
        )
    }
}

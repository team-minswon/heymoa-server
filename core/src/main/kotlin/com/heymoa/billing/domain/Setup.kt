package com.heymoa.billing.domain

import java.time.Instant

class Setup private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val actorUserId: String,
    val purpose: SetupPurpose,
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

    var failureCode: String? = failureCode
        private set

    init {
        require(purpose != SetupPurpose.REPLACE || purchaseCycleId == null) { "카드 교체 등록은 cycle 을 잇지 않습니다" }
        require(status != SetupStatus.ISSUED || (issuedMethodId != null && issuedAt != null)) { "ISSUED 는 수단이 있어야 합니다" }
    }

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

    fun issueUnknown() {
        moveTo(SetupStatus.ISSUE_UNKNOWN)
        leaseUntil = null
    }

    fun cancel(code: String) {
        moveTo(SetupStatus.CANCELED)
        failureCode = code
    }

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
            expiresAt: Instant,
            chargeGeneration: Long,
            plan: PlanSnapshot,
        ): Setup = Setup(
            id = null,
            subscriptionId = contract.subscriptionId,
            contractId = requireNotNull(contract.id) { "저장되지 않은 계약입니다" },
            actorUserId = actorUserId,
            purpose = purpose,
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
            id, subscriptionId, contractId, actorUserId, purpose, expiresAt,
            chargeGenerationSnapshot, plan, purchaseCycleId, status, issuedMethodId, issuedAt, leaseUntil, failureCode,
            createdAt,
        )
    }
}

package com.heymoa.billing.domain

import java.time.Duration
import java.time.Instant

class Subscription private constructor(
    val id: String?,
    val workspaceId: String,
    val workspaceNameSnapshot: String,
    activeContractId: String?,
    status: SubscriptionStatus,
    closedReason: SubscriptionClosedReason?,
    planCode: String?,
    policyVersion: String?,
    nextCycleNumber: Long,
    anchor: BillingAnchor?,
    currentPeriod: BillingPeriod?,
    currentPaidCycleId: String?,
    cancelAtPeriodEnd: Boolean,
    acceptNewGrants: Boolean,
    chargeGeneration: Long,
    version: Long,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    pastDueEndsAt: Instant? = null,
    autoRetryAt: Instant? = null,
    autoRetries: Int = 0,
) {
    var activeContractId: String? = activeContractId
        private set
    var status: SubscriptionStatus = status
        private set
    var closedReason: SubscriptionClosedReason? = closedReason
        private set
    var planCode: String? = planCode
        private set
    var policyVersion: String? = policyVersion
        private set
    var nextCycleNumber: Long = nextCycleNumber
        private set
    var anchor: BillingAnchor? = anchor
        private set
    var currentPeriod: BillingPeriod? = currentPeriod
        private set
    var currentPaidCycleId: String? = currentPaidCycleId
        private set
    var cancelAtPeriodEnd: Boolean = cancelAtPeriodEnd
        private set
    var acceptNewGrants: Boolean = acceptNewGrants
        private set

    var chargeGeneration: Long = chargeGeneration
        private set
    var version: Long = version
        private set

    var pastDueEndsAt: Instant? = pastDueEndsAt
        private set

    var autoRetryAt: Instant? = autoRetryAt
        private set

    var autoRetries: Int = autoRetries
        private set

    init {
        require(workspaceNameSnapshot.length <= MAX_WORKSPACE_NAME_LENGTH) { "공간 이름 스냅샷이 너무 깁니다" }
        require(nextCycleNumber >= 1 && chargeGeneration >= 0 && version >= 0)
        require((status == SubscriptionStatus.ENDED) == (closedReason != null)) { "ENDED 와 종료 사유는 함께입니다" }
        require((status == SubscriptionStatus.PAST_DUE) == (pastDueEndsAt != null)) { "PAST_DUE 와 유예 끝은 함께입니다" }
        require(autoRetryAt == null || status == SubscriptionStatus.PAST_DUE) { "자동 재시도 예약은 미납 유예 중에만 있습니다" }
        require(autoRetries >= 0)
    }

    fun connectContract(contractId: String) {
        val paying = status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.PAST_DUE
        check(activeContractId == null || !paying) {
            "유료 구독의 계약은 바꿀 수 없습니다: subscriptionId=$id"
        }
        activeContractId = contractId
        version++
    }

    fun allocateCycleNumber(): Long = nextCycleNumber.also {
        nextCycleNumber++
        version++
    }

    fun activate(
        planCode: String,
        policyVersion: String,
        anchor: BillingAnchor,
        period: BillingPeriod,
        paidCycleId: String,
    ) {
        moveTo(SubscriptionStatus.ACTIVE)
        closedReason = null
        this.planCode = planCode
        this.policyVersion = policyVersion
        this.anchor = anchor
        currentPeriod = period
        currentPaidCycleId = paidCycleId
        cancelAtPeriodEnd = false
        acceptNewGrants = true
    }

    fun nextPeriod(): BillingPeriod = checkNotNull(anchor) { "기준점이 없는 구독입니다: subscriptionId=$id" }
        .periodAfter(checkNotNull(currentPeriod) { "기간이 없는 구독입니다: subscriptionId=$id" })

    fun renewalDueAt(now: Instant): Boolean =
        status == SubscriptionStatus.ACTIVE && currentPeriod?.let { now >= it.end } == true

    fun renewalOverdueAt(now: Instant, overdueAfter: Duration): Boolean =
        renewalDueAt(now) && currentPeriod?.let { now > it.end + overdueAfter } == true

    fun awaitingRenewal(now: Instant, openCycle: Cycle?): Boolean =
        renewalDueAt(now) && openCycle?.kind == CycleKind.RENEWAL && openCycle.subscriptionId == id

    fun renew(period: BillingPeriod, paidCycleId: String) {
        check(status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.PAST_DUE) {
            "ACTIVE·PAST_DUE 구독만 갱신합니다: status=$status, subscriptionId=$id"
        }
        check(currentPeriod?.end == period.start) { "이어지지 않는 갱신 기간입니다: subscriptionId=$id" }
        if (status == SubscriptionStatus.PAST_DUE) {
            moveTo(SubscriptionStatus.ACTIVE)
            pastDueEndsAt = null
            clearAutoRetry()
        } else {
            version++
        }
        currentPeriod = period
        currentPaidCycleId = paidCycleId
    }

    fun markPastDue(endsAt: Instant) {
        moveTo(SubscriptionStatus.PAST_DUE)
        pastDueEndsAt = endsAt
        autoRetryAt = null
        autoRetries = 0
    }

    fun scheduleAutoRetry(at: Instant) {
        check(status == SubscriptionStatus.PAST_DUE) { "미납 유예 중에만 자동 재시도를 예약합니다: subscriptionId=$id" }
        autoRetryAt = at
        autoRetries++
        version++
    }

    fun clearAutoRetry() {
        if (autoRetryAt == null) return
        autoRetryAt = null
        version++
    }

    fun autoRetryDueAt(now: Instant): Boolean =
        status == SubscriptionStatus.PAST_DUE && autoRetryAt?.let { now >= it } == true && !pastDueExpiredAt(now)

    fun pastDueExpiredAt(now: Instant): Boolean =
        status == SubscriptionStatus.PAST_DUE && pastDueEndsAt?.let { now >= it } == true

    fun scheduleCancel() {
        check(status == SubscriptionStatus.ACTIVE) { "ACTIVE 구독만 해지를 예약합니다: status=$status, subscriptionId=$id" }
        cancelAtPeriodEnd = true
        version++
    }

    fun resume() {
        check(status == SubscriptionStatus.ACTIVE && acceptNewGrants) { "재개할 수 없는 구독입니다: subscriptionId=$id" }
        cancelAtPeriodEnd = false
        version++
    }

    fun end(reason: SubscriptionClosedReason) {
        moveTo(SubscriptionStatus.ENDED)
        closedReason = reason
        pastDueEndsAt = null
        autoRetryAt = null
    }

    fun haltCharges(denyNewGrants: Boolean) {
        chargeGeneration++
        cancelAtPeriodEnd = true
        if (denyNewGrants) acceptNewGrants = false
        autoRetryAt = null
        version++
    }

    fun haltedSince(generationSnapshot: Long): Boolean = chargeGeneration != generationSnapshot || !acceptNewGrants

    private fun moveTo(next: SubscriptionStatus) {
        check(status.canTransitionTo(next)) { "구독 상태 전이가 허용되지 않습니다: $status -> $next, subscriptionId=$id" }
        status = next
        version++
    }

    companion object {
        const val MAX_WORKSPACE_NAME_LENGTH = 100

        fun open(workspaceId: String, workspaceName: String): Subscription = Subscription(
            id = null,
            workspaceId = workspaceId,
            workspaceNameSnapshot = workspaceName.take(MAX_WORKSPACE_NAME_LENGTH),
            activeContractId = null,
            status = SubscriptionStatus.FREE,
            closedReason = null,
            planCode = null,
            policyVersion = null,
            nextCycleNumber = 1,
            anchor = null,
            currentPeriod = null,
            currentPaidCycleId = null,
            cancelAtPeriodEnd = false,
            acceptNewGrants = true,
            chargeGeneration = 0,
            version = 0,
            createdAt = null,
            updatedAt = null,
        )

        fun restore(
            id: String,
            workspaceId: String,
            workspaceNameSnapshot: String,
            activeContractId: String?,
            status: SubscriptionStatus,
            closedReason: SubscriptionClosedReason?,
            planCode: String?,
            policyVersion: String?,
            nextCycleNumber: Long,
            anchor: BillingAnchor?,
            currentPeriod: BillingPeriod?,
            currentPaidCycleId: String?,
            cancelAtPeriodEnd: Boolean,
            acceptNewGrants: Boolean,
            chargeGeneration: Long,
            version: Long,
            createdAt: Instant,
            updatedAt: Instant,
            pastDueEndsAt: Instant? = null,
            autoRetryAt: Instant? = null,
            autoRetries: Int = 0,
        ): Subscription = Subscription(
            id, workspaceId, workspaceNameSnapshot, activeContractId, status, closedReason, planCode, policyVersion,
            nextCycleNumber, anchor, currentPeriod, currentPaidCycleId, cancelAtPeriodEnd, acceptNewGrants,
            chargeGeneration, version, createdAt, updatedAt, pastDueEndsAt, autoRetryAt, autoRetries,
        )
    }
}

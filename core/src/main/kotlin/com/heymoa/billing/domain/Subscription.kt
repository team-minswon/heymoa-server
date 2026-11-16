package com.heymoa.billing.domain

import java.time.Duration
import java.time.Instant

/**
 * 공간별 금전 업무의 root(`billing_subscriptions`). 공간당 하나이고 처음 구매를 시작할 때 FREE 로 만든다.
 *
 * 문자열 ACTIVE 만으로 권한을 주지 않는다 — 녹음 권한은 [EntitlementGrant] 로 판정한다. PG scope 는 [activeContractId] 가 가리키는
 * [Contract] 에 있다. 바꾸는 메서드는 모두 [version] 을 올린다(명령의 `expectedVersion` 비교용, `@Version` 이 아니다).
 * [id] 와 감사 시각은 저장 전 null 이다.
 */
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

    /** 청구 허용 정책의 세대. 해지·삭제·담당자 이탈처럼 진행 중 승인 결과의 허용을 바꾸는 명령만 올린다. */
    var chargeGeneration: Long = chargeGeneration
        private set
    var version: Long = version
        private set

    /** 미납 유예의 끝(APP-1623). PAST_DUE 일 때만 있다 — 거절 확정 시각 + `billing.past-due-grace`. */
    var pastDueEndsAt: Instant? = pastDueEndsAt
        private set

    /**
     * 미납 유예 중 같은 갱신 회차를 같은 카드로 다시 청구할 시각(APP-1629). PAST_DUE 일 때만 있다. 시도는 미리 만들지 않는다 — 갱신 tick 이 이
     * 시각에 root 를 잠근 채 다시 보고 그때 만든다(미리 만든 PENDING 시도는 미정산이라 카드 재등록·해지·유예 종료를 막는다).
     */
    var autoRetryAt: Instant? = autoRetryAt
        private set

    /** 이번 미납에서 예약한 자동 재시도 수. 미납이 새로 시작될 때 0 이다. */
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

    /**
     * 처음 연결하거나, 새 구매를 시작할 때 어댑터의 상점·모드가 붙어 있는 계약과 다르면 새 계약으로 바꾼다(D04 8번). 유료(ACTIVE) 구독의
     * 계약은 바꾸지 않는다 — 갱신·환불이 원 계약으로 간다.
     */
    fun connectContract(contractId: String) {
        val paying = status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.PAST_DUE
        check(activeContractId == null || !paying) {
            "유료 구독의 계약은 바꿀 수 없습니다: subscriptionId=$id"
        }
        activeContractId = contractId
        version++
    }

    /** 다음 cycle 번호를 하나 집는다. root 잠금 아래에서만 부르고 곧바로 저장한다. */
    fun allocateCycleNumber(): Long = nextCycleNumber.also {
        nextCycleNumber++
        version++
    }

    /** 첫 구매·재구매 승인이 확정됐다. 기간·anchor 는 그 승인 시각으로 정한다. */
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

    /** 지금 기간 바로 다음 기간. 갱신은 이 값을 예정 기간으로 미리 고정한다(늦게 성공해도 밀지 않는다). */
    fun nextPeriod(): BillingPeriod = checkNotNull(anchor) { "기준점이 없는 구독입니다: subscriptionId=$id" }
        .periodAfter(checkNotNull(currentPeriod) { "기간이 없는 구독입니다: subscriptionId=$id" })

    /** 갱신할 때가 됐는가 — 유료 기간이 [now] 에 끝났다. 해지 예약·청구 중단 여부는 부르는 쪽이 본다. */
    fun renewalDueAt(now: Instant): Boolean =
        status == SubscriptionStatus.ACTIVE && currentPeriod?.let { now >= it.end } == true

    /**
     * 갱신을 열기에는 너무 늦었는가 — 유료 기간이 끝난 지 [overdueAfter] 넘게 지났다. 갱신은 [nextPeriod] 로 열리므로 이때 열면 그동안 Free 로
     * 지낸 지나간 기간을 청구한다. 갱신 회차가 아직 없을 때만 묻는다(열린 회차는 그 결과를 기다린다).
     */
    fun renewalOverdueAt(now: Instant, overdueAfter: Duration): Boolean =
        renewalDueAt(now) && currentPeriod?.let { now > it.end + overdueAfter } == true

    /**
     * 기간이 끝나 갱신 회차([openCycle])가 열려 승인 결과를 기다리는가. 이 동안에도 해지 예약을 받는다 — 해지 명령과 조회의
     * `CANCEL_SUBSCRIPTION` 이 같은 규칙으로 본다.
     */
    fun awaitingRenewal(now: Instant, openCycle: Cycle?): Boolean =
        renewalDueAt(now) && openCycle?.kind == CycleKind.RENEWAL && openCycle.subscriptionId == id

    /** 갱신 승인이 확정됐다. 예정 기간을 그대로 지금 기간으로 삼는다. 미납 유예 중이면(새 카드의 재청구) ACTIVE 로 돌아온다. */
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

    /** 갱신 승인이 확정 거절됐다(APP-1623). 갱신 cycle 은 열어 둔 채 [endsAt] 까지 미납 유예다. */
    fun markPastDue(endsAt: Instant) {
        moveTo(SubscriptionStatus.PAST_DUE)
        pastDueEndsAt = endsAt
        autoRetryAt = null
        autoRetries = 0
    }

    /** 미납 유예 중 [at] 에 같은 갱신 회차를 다시 청구하도록 예약한다. 예약할 때마다 횟수가 하나 는다. */
    fun scheduleAutoRetry(at: Instant) {
        check(status == SubscriptionStatus.PAST_DUE) { "미납 유예 중에만 자동 재시도를 예약합니다: subscriptionId=$id" }
        autoRetryAt = at
        autoRetries++
        version++
    }

    /** 자동 재시도 예약을 지운다(시도를 만들었거나, 더 할 수 없거나, 새 카드 청구가 이어받았다). 예약이 없으면 그대로다. */
    fun clearAutoRetry() {
        if (autoRetryAt == null) return
        autoRetryAt = null
        version++
    }

    /** 자동 재시도 시각이 [now] 에 됐고 유예가 아직 끝나지 않았는가. */
    fun autoRetryDueAt(now: Instant): Boolean =
        status == SubscriptionStatus.PAST_DUE && autoRetryAt?.let { now >= it } == true && !pastDueExpiredAt(now)

    /** 미납 유예가 [now] 에 끝났는가. */
    fun pastDueExpiredAt(now: Instant): Boolean =
        status == SubscriptionStatus.PAST_DUE && pastDueEndsAt?.let { now >= it } == true

    /** 해지 예약. 기간 끝에 갱신하지 않고 ENDED 로 닫는다. PG 를 부르지 않는다. 가능한지(ACTIVE·기간 안 또는 갱신 결과 대기)는 명령이 잠근 뒤 본다. */
    fun scheduleCancel() {
        check(status == SubscriptionStatus.ACTIVE) { "ACTIVE 구독만 해지를 예약합니다: status=$status, subscriptionId=$id" }
        cancelAtPeriodEnd = true
        version++
    }

    /** 해지 예약을 푼다. 청구 중단(새 권한 금지)은 풀지 않는다 — 그 판단은 명령이 결제자·권한으로 한다. */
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

    /**
     * 진행 중 청구의 결과로 새 권한을 주지 않게 세대를 올리고 자동 갱신을 멈춘다(해지·삭제·담당자 이탈). 이미 커밋된 지급은 건드리지 않는다.
     * [denyNewGrants] 면 이후 승인 결과도 권한으로 바꾸지 않는다(공간 삭제).
     */
    fun haltCharges(denyNewGrants: Boolean) {
        chargeGeneration++
        cancelAtPeriodEnd = true
        if (denyNewGrants) acceptNewGrants = false
        // 중단된 청구를 다시 시도한다고 안내하지 않게 예약도 지운다(실행 가드는 세대로 따로 막는다)
        autoRetryAt = null
        version++
    }

    /** [generationSnapshot] 으로 연 청구가 그 뒤 중단됐는가(세대가 바뀌었거나 새 권한 금지). */
    fun haltedSince(generationSnapshot: Long): Boolean = chargeGeneration != generationSnapshot || !acceptNewGrants

    private fun moveTo(next: SubscriptionStatus) {
        check(status.canTransitionTo(next)) { "구독 상태 전이가 허용되지 않습니다: $status -> $next, subscriptionId=$id" }
        status = next
        version++
    }

    companion object {
        /** DB `workspace_name_snapshot VARCHAR(100)` 과 같다. */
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

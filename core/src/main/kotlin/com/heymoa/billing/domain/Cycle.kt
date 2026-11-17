package com.heymoa.billing.domain

import java.time.Instant

class Cycle private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val cycleNumber: Long,
    val kind: CycleKind,
    status: CycleStatus,
    val scheduledPeriod: BillingPeriod?,
    period: BillingPeriod?,
    val planSnapshot: PlanSnapshot,
    val createdAt: Instant?,
) {
    var status: CycleStatus = status
        private set

    var period: BillingPeriod? = period
        private set

    val amountKrw: Long get() = planSnapshot.amountKrw

    init {
        require(cycleNumber >= 1)
        require(kind != CycleKind.RENEWAL || scheduledPeriod != null) { "갱신 cycle 은 예정 기간이 있어야 합니다" }
        val settled = status == CycleStatus.PAID || status == CycleStatus.REFUNDED
        require(!settled || period != null) { "확정 cycle 은 기간이 있어야 합니다" }
    }

    fun markPaid(period: BillingPeriod) {
        moveTo(CycleStatus.PAID)
        this.period = period
    }

    fun markRefunded() = moveTo(CycleStatus.REFUNDED)

    fun abandon() = moveTo(CycleStatus.ABANDONED)

    private fun moveTo(next: CycleStatus) {
        check(status.canTransitionTo(next)) { "cycle 상태 전이가 허용되지 않습니다: $status -> $next, cycleId=$id" }
        status = next
    }

    companion object {
        fun purchase(subscriptionId: String, contractId: String, cycleNumber: Long, plan: PlanSnapshot): Cycle = Cycle(
            null, subscriptionId, contractId, cycleNumber, CycleKind.PURCHASE, CycleStatus.OPEN, null, null, plan, null,
        )

        fun renewal(
            subscriptionId: String,
            contractId: String,
            cycleNumber: Long,
            scheduledPeriod: BillingPeriod,
            plan: PlanSnapshot,
        ): Cycle = Cycle(
            null, subscriptionId, contractId, cycleNumber, CycleKind.RENEWAL, CycleStatus.OPEN, scheduledPeriod,
            null, plan, null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            contractId: String,
            cycleNumber: Long,
            kind: CycleKind,
            status: CycleStatus,
            scheduledPeriod: BillingPeriod?,
            period: BillingPeriod?,
            planSnapshot: PlanSnapshot,
            createdAt: Instant,
        ): Cycle = Cycle(
            id, subscriptionId, contractId, cycleNumber, kind, status, scheduledPeriod, period, planSnapshot, createdAt,
        )
    }
}

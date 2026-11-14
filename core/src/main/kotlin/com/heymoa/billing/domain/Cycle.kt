package com.heymoa.billing.domain

import java.time.Instant

/**
 * 결제 업무 한 건(`billing_cycles`). root 당 OPEN 하나이고, 생성 때 contract 를 고정해 같은 OPEN cycle 의 재시도를 다른 PG 로 넘기지 않는다.
 * 승인이 확정 거절되면 그 결과 TX 가 ABANDONED 로 닫는다(다시 청구하지 않는다, 2026-11-11). 금액은 [planSnapshot] 에서 정해지고 덮어쓰지 않는다.
 */
class Cycle private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val cycleNumber: Long,
    val kind: CycleKind,
    status: CycleStatus,
    /** 갱신 예정 기간. RENEWAL 이면 있다. */
    val scheduledPeriod: BillingPeriod?,
    period: BillingPeriod?,
    val planSnapshot: PlanSnapshot,
    val createdAt: Instant?,
) {
    var status: CycleStatus = status
        private set

    /** 승인 뒤 확정한 기간. 첫 구매는 OPEN 동안 null 이다. */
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

    /** 확정 실패만 있고 미정산·수동 확인이 없을 때만 부른다. 그 확인은 부르는 쪽이 잠금 아래에서 한다. */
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

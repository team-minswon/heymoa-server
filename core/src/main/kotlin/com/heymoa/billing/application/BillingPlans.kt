package com.heymoa.billing.application

import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.infra.BillingProperties

/** 청구 수량. 좌석 과금이 들어오기 전까지 공간당 1 이다. */
const val BILLED_QUANTITY = 1L

/**
 * 청구할 상품 조건을 굳힌다. **금액은 여기 한 곳에서 `단가 × 수량` 으로 정한다** — 구매(등록)가 이 함수를 거치고, 갱신은 설정을 다시 읽지
 * 않고 직전에 결제한 회차의 스냅샷(동의한 조건)을 잇는다(`RenewSubscriptionHandler`).
 * 유료는 녹음 무제한이라 제공량은 null 이다.
 */
fun planSnapshotOf(
    properties: BillingProperties,
    testPaymentNotice: TestPaymentNotice?,
    quantity: Long = BILLED_QUANTITY,
): PlanSnapshot {
    require(quantity >= 1) { "청구 수량은 1 이상입니다: $quantity" }
    return PlanSnapshot(
        planCode = properties.plan.code,
        policyVersion = properties.plan.policyVersion,
        amountKrw = Math.multiplyExact(properties.plan.amountKrw, quantity),
        currency = PlanSnapshot.KRW,
        recordingAllowanceMinutes = null,
        agreementVersion = properties.agreementVersion,
        testPaymentNotice = testPaymentNotice,
    )
}

/**
 * 기간 끝에 갱신하지 않고 닫을 사유. null 이면 갱신을 연다. 해지 예약·청구 중단이면 `canceled`, 동의한 상품 버전이 지금 설정과 다르면
 * `policy_changed` 다(새 동의 없이 청구하지 않는다). 갱신 처리기와 요금제 조회의 다음 결제 금액이 이것 하나로 본다.
 */
fun renewalEndReason(root: Subscription, properties: BillingProperties): String? = when {
    root.cancelAtPeriodEnd || !root.acceptNewGrants -> "canceled"
    root.policyVersion != properties.plan.policyVersion -> "policy_changed"
    else -> null
}

/**
 * 다음 갱신이 이어 받는 상품 조건 — 설정이 아니라 직전에 결제한 회차의 스냅샷(동의한 조건)이다. 금액 설정만 바꿔 기존 구독자에게 재동의 없이
 * 새 금액을 청구하지 않는다(가격을 바꾸려면 상품 버전을 올린다). 갱신 처리기의 청구액과 요금제 조회의 다음 결제 금액이 이것 하나를 읽는다.
 */
fun agreedPlanOf(root: Subscription, cycles: CycleRepository): PlanSnapshot? =
    root.currentPaidCycleId?.let(cycles::findById)?.planSnapshot

/** 유료 구독이 끝난 제품 사건(`billing_subscription_ended`). 종료 사유를 남기는 세 자리(기간 만료·갱신 거절·환불)가 같은 모양으로 낸다. */
fun subscriptionEnded(payerUserId: String, workspaceId: String, reason: String): ProductEvent =
    ProductEvent(ProductEventName.BILLING_SUBSCRIPTION_ENDED, payerUserId, workspaceId, mapOf("reason" to reason))

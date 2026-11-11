package com.heymoa.billing.application

import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.TestPaymentNotice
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

package com.heymoa.billing.application

import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.infra.BillingProperties

fun planSnapshotOf(properties: BillingProperties, testPaymentNotice: TestPaymentNotice?): PlanSnapshot = PlanSnapshot(
    planCode = properties.plan.code,
    policyVersion = properties.plan.policyVersion,
    amountKrw = properties.plan.amountKrw,
    currency = PlanSnapshot.KRW,
    recordingAllowanceMinutes = null,
    agreementVersion = properties.agreementVersion,
    testPaymentNotice = testPaymentNotice,
)

fun renewalEndReason(root: Subscription, properties: BillingProperties): String? = when {
    root.cancelAtPeriodEnd || !root.acceptNewGrants -> "canceled"
    root.policyVersion != properties.plan.policyVersion -> "policy_changed"
    else -> null
}

fun agreedPlanOf(root: Subscription, cycles: CycleRepository): PlanSnapshot? =
    root.currentPaidCycleId?.let(cycles::findById)?.planSnapshot

fun subscriptionEnded(payerUserId: String, workspaceId: String, reason: String): ProductEvent =
    ProductEvent(ProductEventName.BILLING_SUBSCRIPTION_ENDED, payerUserId, workspaceId, mapOf("reason" to reason))

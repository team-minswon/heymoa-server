package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingPaymentDetail
import com.heymoa.billing.domain.PaymentAttempt
import org.springframework.stereotype.Component

@Component
class BillingPaymentViewHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val refunds: RefundRepository,
) {
    fun detailOf(attempt: PaymentAttempt, userId: String): BillingPaymentDetail {
        val root = requireNotNull(subscriptions.findById(attempt.subscriptionId))
        val cycle = requireNotNull(cycles.findById(attempt.cycleId))
        val method = methods.findById(attempt.paymentMethodId)
        val refund = refunds.findLatestByAttemptId(requireNotNull(attempt.id))
        return BillingPaymentDetail(
            paymentId = requireNotNull(attempt.id),
            workspaceId = root.workspaceId,
            workspaceName = root.workspaceNameSnapshot,
            cycleId = attempt.cycleId,
            kind = cycle.kind,
            cycleStatus = cycle.status,
            attemptNumber = attempt.attemptNumber,
            status = attempt.status,
            amountKrw = attempt.amountKrw,
            currency = attempt.currency,
            period = cycle.period ?: cycle.scheduledPeriod,
            completedAt = attempt.completedAt,
            errorCode = attempt.errorCode,
            maskedCard = method?.maskedCard,
            payerIsMe = method?.payerUserId == userId,
            refundStatus = refund?.status,
            refundOrigin = refund?.origin,
            receiptUrl = attempt.receiptUrl,
        )
    }
}

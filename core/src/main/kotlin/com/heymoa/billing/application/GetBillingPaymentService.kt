package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingPaymentDetail
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 공간 결제 상세(ADMIN). 비멤버는 404, ADMIN 이 아니면 403, 이 공간의 결제가 아니면 404 `BILLING_PAYMENT_NOT_FOUND` 다. */
@Service
class GetBillingPaymentService(
    private val access: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val view: BillingPaymentViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String, paymentId: String): BillingPaymentDetail {
        access.requireAdmin(workspaceId, userId)
        val subscriptionId = subscriptions.findByWorkspaceId(workspaceId)?.id ?: throw BillingPaymentNotFoundException()
        val attempt = attempts.findById(paymentId)?.takeIf { it.subscriptionId == subscriptionId }
            ?: throw BillingPaymentNotFoundException()
        return view.detailOf(attempt, userId)
    }
}

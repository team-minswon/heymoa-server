package com.heymoa.billing.application

import com.heymoa.billing.application.dto.WorkspaceBillingPayment
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceBillingPaymentsService(
    private val access: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val users: UserRepository,
    private val view: BillingPaymentViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceBillingPayment> {
        access.requireAdmin(workspaceId, userId)
        val subscriptionId = subscriptions.findByWorkspaceId(workspaceId)?.id ?: return emptyList()
        val found = attempts.findAllBySubscriptionId(subscriptionId, GetMyBillingPaymentsService.MAX_ITEMS)
        val payerOf = found.map { it.paymentMethodId }.distinct()
            .associateWith { methods.findById(it)?.payerUserId }
        val nameOf = users.findAllByIdIn(payerOf.values.filterNotNull().distinct())
            .filterNot { it.isDeleted }
            .associate { requireNotNull(it.id) to it.name }
        return found.map {
            WorkspaceBillingPayment(
                payment = view.detailOf(it, userId).copy(maskedCard = null),
                payerName = payerOf[it.paymentMethodId]?.let(nameOf::get),
            )
        }
    }
}

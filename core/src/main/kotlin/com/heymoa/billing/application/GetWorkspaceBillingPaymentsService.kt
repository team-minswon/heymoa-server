package com.heymoa.billing.application

import com.heymoa.billing.application.dto.WorkspaceBillingPayment
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 공간 결제 내역(ADMIN 누구나 — 결제자가 아니어도). 비멤버는 404, ADMIN 이 아니면 403 이다(공간 결제 상세와 같은 검사). 이 공간 root 의
 * 시도만 최신순으로 주고 아직 보내지 않은 PENDING 은 뺀다. 결제자 이름을 더하고 카드 표시값은 싣지 않는다.
 */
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

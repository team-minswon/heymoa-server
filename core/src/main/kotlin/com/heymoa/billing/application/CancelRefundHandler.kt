package com.heymoa.billing.application

import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Component
class CancelRefundHandler(
    private val refunds: RefundRepository,
    private val attempts: PaymentAttemptRepository,
    private val registry: BillingProviderRegistry,
    private val results: ApplyRefundResultHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    fun cancel(claimed: Refund, clock: Clock) {
        val refundId = requireNotNull(claimed.id)
        val dispatched = transactionTemplate.execute {
            val refund = refunds.findByIdForUpdate(refundId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == RefundStatus.PROCESSING }
                ?: return@execute null
            refund.recordDispatch(clock.instant())
            refunds.save(refund)
        } ?: return
        val original = originalOf(dispatched)
        val result = registry.portFor(dispatched.scope).cancel(
            CancelRequest(
                scope = dispatched.scope,
                orderId = original.orderId,
                approvedAt = requireNotNull(original.approvedAt),
                amountKrw = dispatched.amountKrw,
                reasonCode = dispatched.reasonCode,
                paymentKey = requireNotNull(original.paymentKey),
            ),
        )
        val lookup: CancelLookupResult = when (result) {
            is CancelCompleted -> result
            is CancelRejected -> result
            is CancelUnknown -> result
        }
        results.apply(refundId, claimed.claimGeneration, lookup, clock.instant())
    }

    fun recover(claimed: Refund, clock: Clock) {
        if (claimed.firstDispatchedAt == null) return cancel(claimed, clock)
        val original = originalOf(claimed)
        val found = registry.portFor(claimed.scope).findCancel(
            FindCancelRequest(
                claimed.scope,
                original.orderId,
                requireNotNull(original.approvedAt),
                claimed.amountKrw,
                requireNotNull(original.paymentKey),
            ),
        )
        if (found == CancelLookupResult.NotFound && !claimed.requiresManualReview) return cancel(claimed, clock)
        results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, clock.instant())
    }

    private fun originalOf(refund: Refund) = requireNotNull(attempts.findById(refund.paymentAttemptId))
}

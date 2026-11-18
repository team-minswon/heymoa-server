package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

@Component
class ApplyRefundResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val methods: PaymentMethodRepository,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: BillingMetrics,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(refundId: String, claimGeneration: Long, result: CancelLookupResult, now: Instant) {
        transactionTemplate.executeWithoutResult {
            val ref = refunds.findRefById(refundId) ?: return@executeWithoutResult
            val cycleId = requireNotNull(attempts.findRefById(ref.paymentAttemptId)).cycleId
            val root = requireNotNull(subscriptions.findByIdForUpdate(ref.subscriptionId))
            val cycle = requireNotNull(cycles.findByIdForUpdate(cycleId))
            val refund = requireNotNull(refunds.findByIdForUpdate(refundId))
            withLogContext(LogContext.WORKSPACE_ID to root.workspaceId) {
                when (result) {
                    is CancelCompleted -> completed(root, cycle, refund, result, now)
                    is CancelRejected -> rejected(root, refund, result, now)
                    is CancelUnknown, CancelLookupResult.NotFound -> unknown(root, refund, claimGeneration, now)
                }
            }
        }
    }

    private fun completed(root: Subscription, cycle: Cycle, refund: Refund, result: CancelCompleted, now: Instant) {
        when (refund.status) {
            RefundStatus.SUCCEEDED -> {
                if (refund.remoteTransactionKey != result.transactionKey) contradiction(root, refund, "CANCEL_MISMATCH")
                return
            }

            RefundStatus.FAILED -> {
                contradiction(root, refund, "CANCELED_AFTER_REJECT")
                return
            }

            else -> claimIfNeeded(refund, now)
        }
        refund.succeed(result.transactionKey, now)
        refunds.save(refund)
        settleMoney(root, cycle, refund, now)
    }

    internal fun settleMoney(root: Subscription, cycle: Cycle, refund: Refund, now: Instant) {
        val paidCycle = attempts.findById(refund.paymentAttemptId)?.status == AttemptStatus.SUCCEEDED
        if (paidCycle && cycle.status == CycleStatus.PAID) cycles.save(cycle.apply { markRefunded() })
        val grant = grants.findBySourcePaymentAttemptId(refund.paymentAttemptId)
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.also { grants.save(it.apply { revoke(now) }) }
        val ended = paidCycle && root.currentPaidCycleId == cycle.id &&
            (root.status == SubscriptionStatus.ACTIVE || root.status == SubscriptionStatus.PAST_DUE)
        if (ended) {
            subscriptions.save(root.apply { end(SubscriptionClosedReason.REFUNDED) })
            cycles.findOpenBySubscriptionIdForUpdate(requireNotNull(root.id))?.let { open ->
                cycles.save(open.apply { abandon() })
                grants.revokeRenewalPending(refund.subscriptionId, requireNotNull(open.id), now)
            }
            keyDeletion.request(requireNotNull(root.id), "refunded", now)
        }
        metrics.refund(BillingMetrics.SUCCEEDED)
        log.info(
            "결제 환불 반영 완료: workspaceId={}, subscriptionId={}, refundId={}, attemptId={}, orderId={}, origin={}, " +
                "amountKrw={}, grantRevoked={}, rootEnded={}",
            root.workspaceId,
            root.id,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            refund.origin,
            refund.amountKrw,
            grant != null,
            ended,
        )
        val payerUserId = attempts.findById(refund.paymentAttemptId)?.paymentMethodId
            ?.let(methods::findById)?.payerUserId ?: return
        outbox.save(
            OutboxEvent.of(
                eventType = BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED.name,
                aggregateId = requireNotNull(refund.id),
                payload = mapOf("refundId" to refund.id, "recipientUserId" to payerUserId, "proEnded" to ended),
                now = clock.instant(),
            ),
        )
        productEvents.record(
            ProductEvent(
                ProductEventName.BILLING_PAYMENT_REFUNDED,
                payerUserId,
                root.workspaceId,
                mapOf("origin" to refund.origin.name.lowercase(), "amount_krw" to refund.amountKrw),
            ),
        )
        if (ended) productEvents.record(subscriptionEnded(payerUserId, root.workspaceId, "refunded"))
    }

    private fun rejected(root: Subscription, refund: Refund, result: CancelRejected, now: Instant) {
        when (refund.status) {
            RefundStatus.SUCCEEDED -> contradiction(root, refund, "REJECTED_AFTER_CANCEL")

            RefundStatus.FAILED -> Unit

            else -> {
                claimIfNeeded(refund, now)
                refund.reject(sanitizeProviderCode(result.code), now)
                refunds.save(refund)
                metrics.refund(BillingMetrics.REJECTED)
                log.warn(
                    "결제 환불 거절 격리: workspaceId={}, refundId={}, attemptId={}, orderId={}, errorCode={}",
                    root.workspaceId,
                    refund.id,
                    refund.paymentAttemptId,
                    orderIdOf(refund),
                    refund.errorCode,
                )
            }
        }
    }

    private fun unknown(root: Subscription, refund: Refund, claimGeneration: Long, now: Instant) {
        if (refund.status != RefundStatus.PROCESSING || refund.claimGeneration != claimGeneration) return
        refund.markUnknown(now + properties.recheckAfter(claimGeneration), UNKNOWN_CODE)
        if (claimGeneration >= properties.recoveryClaimLimit) refund.flagManualReview()
        refunds.save(refund)
        metrics.refund(BillingMetrics.UNKNOWN)
        log.warn(
            "결제 환불 결과 불명: workspaceId={}, refundId={}, attemptId={}, orderId={}, attempt={}, manualReview={}",
            root.workspaceId,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            claimGeneration,
            refund.requiresManualReview,
        )
    }

    private fun claimIfNeeded(refund: Refund, now: Instant) {
        if (refund.status != RefundStatus.PROCESSING) refund.claim(now + properties.lease)
    }

    private fun contradiction(root: Subscription, refund: Refund, code: String) {
        refund.flagManualReview(code)
        refunds.save(refund)
        log.warn(
            "결제 환불 결과 모순 격리: workspaceId={}, refundId={}, attemptId={}, orderId={}, reason={}",
            root.workspaceId,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            code,
        )
    }

    private fun orderIdOf(refund: Refund): String? = attempts.findById(refund.paymentAttemptId)?.orderId

    companion object {
        private const val UNKNOWN_CODE = "PG_RESULT_UNKNOWN"
    }
}

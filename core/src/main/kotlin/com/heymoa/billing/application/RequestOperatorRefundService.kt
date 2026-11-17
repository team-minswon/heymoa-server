package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingRefundRequested
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RequestOperatorRefundService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val operatorActions: BillingOperatorActionHandler,
    private val operators: OperatorAccessHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: RequestOperatorRefundCommand): BillingRefundRequested {
        operators.require(command.operatorUserId)
        val subscriptionId = attempts.findById(command.paymentAttemptId)?.subscriptionId
            ?: throw BillingPaymentNotFoundException()
        val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
        val fingerprint = BillingCommandHandler.fingerprint(command.paymentAttemptId, command.reason)
        commandHandler.replay(command.operatorUserId, subscriptionId, OPERATION, command.requestKey, fingerprint)?.let {
            return requestedOf(requireNotNull(refunds.findById(it)))
        }
        val paid = requireNotNull(attempts.findById(command.paymentAttemptId))
        if (paid.status != AttemptStatus.SUCCEEDED) throw BillingStateChangedException()

        val refund = refunds.findEffectSlotByAttemptId(command.paymentAttemptId) ?: run {
            if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) throw BillingInProgressException()
            refunds.save(
                Refund.operator(
                    attempt = paid,
                    requestedByUserId = command.operatorUserId,
                    reasonNote = command.reason,
                    idempotencyKey = newIdempotencyKey(),
                    runAt = clock.instant(),
                ),
            ).also {
                val current = paid.cycleId == root.currentPaidCycleId
                if (current && root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd) {
                    subscriptions.save(root.apply { scheduleCancel() })
                }
                log.info(
                    "결제 운영자 환불 접수 완료: userId={}, workspaceId={}, refundId={}, attemptId={}",
                    command.operatorUserId,
                    root.workspaceId,
                    it.id,
                    paid.id,
                )
            }
        }
        commandHandler.record(
            command.operatorUserId,
            subscriptionId,
            OPERATION,
            command.requestKey,
            fingerprint,
            requireNotNull(refund.id),
        )
        val audit = BillingOperatorAction(
            command.operatorUserId,
            BillingOperatorActionKind.REQUEST_REFUND,
            BillingReviewKind.ATTEMPT,
            command.paymentAttemptId,
            root.workspaceId,
            subscriptionId,
            command.reason,
            null,
            command.requestKey,
        )
        operatorActions.replay(audit) ?: operatorActions.record(audit)
        return requestedOf(refund)
    }

    private fun requestedOf(refund: Refund) = BillingRefundRequested(
        requireNotNull(refund.id),
        refund.paymentAttemptId,
        refund.amountKrw,
        refund.origin,
        refund.status,
    )

    companion object {
        private val OPERATION = BillingOperation.REQUEST_REFUND
    }
}

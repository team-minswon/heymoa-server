package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.application.dto.ResolveRefundCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ResolveRefundService(
    private val operatorActions: BillingOperatorActionHandler,
    private val subscriptions: SubscriptionRepository,
    private val refunds: RefundRepository,
    private val refundResults: ApplyRefundResultHandler,
    private val operators: OperatorAccessHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ResolveRefundCommand): BillingOperatorAction {
        operators.require(command.operatorUserId)
        val completed = command.outcome == RefundResolution.COMPLETED
        require(!completed || command.pgTransactionKey != null) { "취소 확정에는 PG 거래 키가 필요합니다" }
        val subscriptionId = refunds.findRefById(command.refundId)?.subscriptionId
            ?: throw BillingPaymentNotFoundException()
        val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
        val candidate = BillingOperatorAction(
            operatorUserId = command.operatorUserId,
            action = if (completed) {
                BillingOperatorActionKind.REFUND_COMPLETED
            } else {
                BillingOperatorActionKind.REFUND_NOT_COMPLETED
            },
            targetKind = BillingReviewKind.REFUND,
            targetId = command.refundId,
            workspaceId = root.workspaceId,
            subscriptionId = subscriptionId,
            reason = command.reason,
            pgTransactionKey = command.pgTransactionKey,
            requestKey = command.requestKey,
        )
        operatorActions.replay(candidate)?.let { return it }

        val refund = requireNotNull(refunds.findById(command.refundId))
        if (!refund.requiresManualReview && refund.status != RefundStatus.UNKNOWN) throw BillingStateChangedException()
        val now = clock.instant()
        when (refund.status) {
            RefundStatus.UNKNOWN, RefundStatus.PROCESSING -> {
                val result = if (completed) {
                    CancelCompleted(requireNotNull(command.pgTransactionKey), now)
                } else {
                    CancelRejected(NOT_COMPLETED_CODE)
                }
                refundResults.apply(command.refundId, refund.claimGeneration, result, now)
            }

            RefundStatus.PENDING -> throw BillingStateChangedException()

            RefundStatus.SUCCEEDED, RefundStatus.FAILED -> Unit
        }
        val settled = requireNotNull(refunds.findByIdForUpdate(command.refundId))
        val agrees = if (completed) {
            settled.status == RefundStatus.SUCCEEDED && settled.remoteTransactionKey == command.pgTransactionKey
        } else {
            settled.status == RefundStatus.FAILED
        }
        if (!agrees) throw BillingStateChangedException()
        if (settled.requiresManualReview) refunds.save(settled.apply { confirmByOperator() })
        val action = operatorActions.record(candidate)
        log.info(
            "결제 운영 명령 완료: userId={}, action={}, refundId={}, workspaceId={}, status={}",
            command.operatorUserId,
            action.action,
            command.refundId,
            root.workspaceId,
            settled.status,
        )
        return action
    }

    private companion object {
        const val NOT_COMPLETED_CODE = "OPERATOR_NOT_COMPLETED"
    }
}

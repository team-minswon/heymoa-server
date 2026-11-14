package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.application.dto.ResolveRefundCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 수동 확인이 걸렸거나 결과 불명으로 남은 환불을 운영자가 PG 화면에서 확인한 결과로 끝낸다(APP-1576). **PG 를 부르지 않는다.**
 *
 * 아직 확정되지 않은 환불(UNKNOWN·PROCESSING)은 [ApplyRefundResultHandler] 로 반영한다 — COMPLETED 면 cycle REFUNDED·지급 회수·(지금 유료
 * cycle 이면) 구독 ENDED/REFUNDED, NOT_COMPLETED 면 거절과 같은 FAILED. 이미 확정된 환불은 말한 결과가 같을 때만 수동 확인을 끝낸다.
 * NOT_COMPLETED 로 끝난 환불은 효과 슬롯 밖이라 같은 승인에 운영자 환불을 다시 걸 수 있다. 감사 한 줄을 같은 TX 에서 남긴다.
 */
@Service
class ResolveRefundService(
    private val operatorActions: BillingOperatorActionHandler,
    private val subscriptions: SubscriptionRepository,
    private val refunds: RefundRepository,
    private val refundResults: ApplyRefundResultHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ResolveRefundCommand): BillingOperatorAction {
        if (!properties.isOperator(command.operatorUserId)) throw BillingPaymentNotFoundException()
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

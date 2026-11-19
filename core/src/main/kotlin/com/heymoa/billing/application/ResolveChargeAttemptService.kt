package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ResolveChargeAttemptService(
    private val operatorActions: BillingOperatorActionHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val chargeResults: ApplyChargeResultHandler,
    private val operators: OperatorAccessHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ResolveChargeAttemptCommand): BillingOperatorAction {
        operators.require(command.operatorUserId)
        val approved = command.outcome == ChargeResolution.APPROVED
        require(!approved || command.pgTransactionKey != null) { "승인 확정에는 PG 결제 키가 필요합니다" }
        val subscriptionId = attempts.findRefById(command.attemptId)?.subscriptionId
            ?: throw BillingPaymentNotFoundException()
        val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
        val candidate = BillingOperatorAction(
            operatorUserId = command.operatorUserId,
            action = if (approved) {
                BillingOperatorActionKind.ATTEMPT_APPROVED
            } else {
                BillingOperatorActionKind.ATTEMPT_NOT_APPROVED
            },
            targetKind = BillingReviewKind.ATTEMPT,
            targetId = command.attemptId,
            workspaceId = root.workspaceId,
            subscriptionId = subscriptionId,
            reason = command.reason,
            pgTransactionKey = command.pgTransactionKey,
            requestKey = command.requestKey,
        )
        operatorActions.replay(candidate)?.let { return it }

        val attempt = requireNotNull(attempts.findById(command.attemptId))
        if (!attempt.requiresManualReview &&
            attempt.status != AttemptStatus.UNKNOWN
        ) {
            throw BillingStateChangedException()
        }
        val now = clock.instant()
        when (attempt.status) {
            AttemptStatus.UNKNOWN, AttemptStatus.PROCESSING -> {
                val result = if (approved) {
                    ChargeApproved(requireNotNull(command.pgTransactionKey), now, attempt.amountKrw)
                } else {
                    ChargeDeclined(NOT_APPROVED_CODE)
                }
                chargeResults.apply(command.attemptId, attempt.claimGeneration, result, now)
            }

            AttemptStatus.PENDING -> throw BillingStateChangedException()

            AttemptStatus.SUCCEEDED, AttemptStatus.FAILED -> Unit
        }
        val settled = requireNotNull(attempts.findByIdForUpdate(command.attemptId))
        val agrees = if (approved) {
            settled.status != AttemptStatus.PROCESSING && settled.status != AttemptStatus.UNKNOWN &&
                settled.paymentKey == command.pgTransactionKey
        } else {
            settled.status == AttemptStatus.FAILED
        }
        if (!agrees) throw BillingStateChangedException()
        if (settled.requiresManualReview) attempts.save(settled.apply { confirmByOperator() })
        val action = operatorActions.record(candidate)
        log.info(
            "결제 운영 명령 완료: userId={}, action={}, attemptId={}, workspaceId={}, status={}",
            command.operatorUserId,
            action.action,
            command.attemptId,
            root.workspaceId,
            settled.status,
        )
        return action
    }

    companion object {
        const val NOT_APPROVED_CODE = "OPERATOR_NOT_APPROVED"
    }
}

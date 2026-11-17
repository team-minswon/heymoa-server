package com.heymoa.billing.application

import com.heymoa.billing.application.dto.AcknowledgeBillingReviewCommand
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AcknowledgeBillingReviewService(
    private val operatorActions: BillingOperatorActionHandler,
    private val reviews: BillingWatchRepository,
    private val operators: OperatorAccessHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AcknowledgeBillingReviewCommand): BillingOperatorAction {
        operators.require(command.operatorUserId)
        if (command.kind == BillingReviewKind.ATTEMPT || command.kind == BillingReviewKind.REFUND) {
            throw BillingStateChangedException()
        }
        val candidate = BillingOperatorAction(
            operatorUserId = command.operatorUserId,
            action = BillingOperatorActionKind.ACKNOWLEDGE,
            targetKind = command.kind,
            targetId = command.targetId,
            workspaceId = null,
            subscriptionId = null,
            reason = command.reason,
            pgTransactionKey = null,
            requestKey = command.requestKey,
        )
        operatorActions.replay(candidate)?.let { return it }
        val review = reviews.findReview(command.kind, command.targetId) ?: throw BillingStateChangedException()
        val action = operatorActions.record(
            candidate.copy(workspaceId = review.workspaceId, subscriptionId = review.subscriptionId),
        )
        log.info(
            "결제 운영 명령 완료: userId={}, action={}, targetKind={}, targetId={}, workspaceId={}",
            command.operatorUserId,
            action.action,
            command.kind,
            command.targetId,
            review.workspaceId,
        )
        return action
    }
}

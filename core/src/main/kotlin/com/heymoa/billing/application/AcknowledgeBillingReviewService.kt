package com.heymoa.billing.application

import com.heymoa.billing.application.dto.AcknowledgeBillingReviewCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 「확인함」(APP-1576) — 회복 불가 등록·격리 거래·키 삭제 수동 확인은 아무것도 막지 않으니 상태를 바꾸지 않고 사람이 봤다는 감사 한 줄만 남긴다.
 * 그 줄이 곧 확인 표시라 목록과 감시 건수에서 빠진다([BillingWatchRepository]). 승인·환불은 결과를 정하는 명령으로만 끝낸다(409).
 */
@Service
class AcknowledgeBillingReviewService(
    private val operatorActions: BillingOperatorActionHandler,
    private val reviews: BillingWatchRepository,
    private val properties: BillingProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AcknowledgeBillingReviewCommand): BillingOperatorAction {
        if (!properties.isOperator(command.operatorUserId)) throw BillingPaymentNotFoundException()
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
        // 이미 확인했거나 대기가 아니면 409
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

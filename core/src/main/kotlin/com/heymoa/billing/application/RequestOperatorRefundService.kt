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
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 문의를 받은 운영자가 결제 한 건을 전액 환불한다(2026-11-11 결정 「환불은 문의로만」). 환불 조건 검사는 없다 — 사람이 판단했다.
 * **PG 를 부르지 않는다** — 취소 의도(USER 환불 PENDING, 실행한 운영자·사유)를 먼저 기록하고 같은 TX 에서 다음 갱신을 멈춘다. 취소는 기존 환불
 * worker([CancelRefundHandler] → [ApplyRefundResultHandler])가 한다.
 *
 * `billing.operator-user-ids` 밖이면 결제가 없을 때와 같은 404 다(입구를 드러내지 않는다). 승인되지 않은(결과 불명 포함) 결제는 409
 * `BILLING_STATE_CHANGED`, 같은 구독에 미정산 거래가 있으면 409 `BILLING_IN_PROGRESS`. 이미 진행 중이거나 끝난 환불(효과 슬롯)이 있으면 새로
 * 만들지 않고 그 환불을 돌려준다. 같은 requestKey 재전송은 같은 환불, 같은 키·다른 본문은 409 `REQUEST_KEY_CONFLICT` 다.
 */
@Service
class RequestOperatorRefundService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val operatorActions: BillingOperatorActionHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: RequestOperatorRefundCommand): BillingRefundRequested {
        if (!properties.isOperator(command.operatorUserId)) throw BillingPaymentNotFoundException()
        val subscriptionId = attempts.findById(command.paymentAttemptId)?.subscriptionId
            ?: throw BillingPaymentNotFoundException()
        // 결제 결과 TX·환불 결과 TX 와 같은 줄에 선다(root 가 먼저)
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
                // 지금 유료 cycle 의 결제면 환불 의도를 기록하는 즉시 다음 갱신을 멈춘다. 환불이 거절돼도 갱신 중단은 남는다(12번 설계 「구매 이후의
                // 명령」). 지난 기간 결제의 환불은 그 결제의 지급만 거두므로 지금 구독의 갱신을 건드리지 않는다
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
        // 운영 명령 감사 기록(APP-1576). 같은 키가 다른 운영 명령에 쓰였으면 409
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

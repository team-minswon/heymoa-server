package com.heymoa.billing.application

import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 수동 확인이 걸렸거나 결과 불명으로 남은 승인 시도를 운영자가 PG 화면에서 확인한 결과로 끝낸다(APP-1576). **PG 를 부르지 않는다.**
 *
 * 아직 확정되지 않은 시도(UNKNOWN·PROCESSING)는 PG 확정 사실과 같은 길인 [ApplyChargeResultHandler] 로 반영한다 — APPROVED 면 권한 지급 또는
 * (줄 수 없으면) 보상 환불, NOT_APPROVED 면 확정 거절과 같이 회차 닫힘·키 삭제 의도·갱신이면 ENDED/UNPAID 와 종료 알림. 이미 확정된 시도는
 * 말한 결과가 그 확정과 같을 때만 수동 확인을 끝내고, 다르면 409 `BILLING_STATE_CHANGED` 다(되돌리지 않는다). 감사 한 줄을 같은 TX 에서 남긴다.
 */
@Service
class ResolveChargeAttemptService(
    private val operatorActions: BillingOperatorActionHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val chargeResults: ApplyChargeResultHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ResolveChargeAttemptCommand): BillingOperatorAction {
        if (!properties.isOperator(command.operatorUserId)) throw BillingPaymentNotFoundException()
        val approved = command.outcome == ChargeResolution.APPROVED
        require(!approved || command.pgTransactionKey != null) { "승인 확정에는 PG 결제 키가 필요합니다" }
        val subscriptionId = attempts.findRefById(command.attemptId)?.subscriptionId
            ?: throw BillingPaymentNotFoundException()
        // 결과 TX 와 같은 줄에 선다(root 가 먼저). 같은 키의 겹친 재전송도 여기서 줄 서 앞 기록을 본다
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
                    // shortcut: 운영자 명령이 PG 승인 시각을 받지 않아 확정 시각을 승인 시각으로 둔다. 그 날짜로 취소가 원 거래를 못
                    // 찾으면 취소가 불명으로 남아 수동 확인으로 간다 — 명령이 승인 시각을 받게 되면 그 값으로 바꾼다
                    ChargeApproved(requireNotNull(command.pgTransactionKey), now, attempt.amountKrw)
                } else {
                    ChargeDeclined(NOT_APPROVED_CODE)
                }
                // 같은 TX 에 참여한다 — 아래 확인·감사 기록이 실패하면 반영도 롤백된다
                chargeResults.apply(command.attemptId, attempt.claimGeneration, result, now)
            }

            // 한 번도 보내지 않은 시도는 PG 에 거래가 없다
            AttemptStatus.PENDING -> throw BillingStateChangedException()

            AttemptStatus.SUCCEEDED, AttemptStatus.FAILED -> Unit
        }
        val settled = requireNotNull(attempts.findByIdForUpdate(command.attemptId))
        val agrees = if (approved) {
            settled.status == AttemptStatus.SUCCEEDED && settled.paymentKey == command.pgTransactionKey
        } else {
            settled.status == AttemptStatus.FAILED
        }
        if (!agrees) throw BillingStateChangedException()
        // 원격 거래 모순 격리가 남아 settle 이 내리지 않은 수동 확인도 사람이 확인했으니 내린다(격리 거래 행은 따로 「확인함」)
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
        /** 운영자가 미승인으로 확정한 시도의 코드. 결과 반영이 제품 사건 사유(`operator`)로 읽는다. */
        const val NOT_APPROVED_CODE = "OPERATOR_NOT_APPROVED"
    }
}

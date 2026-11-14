package com.heymoa.billing.application

import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 집힌(claim) 환불 하나를 실행하거나 복구한다. **TX 밖에서 부른다.** 승인([ChargeAttemptHandler])과 같은 「전송 기록 TX → PG 취소 → 결과 TX」다.
 * 취소 요청에는 원 승인의 주문번호와 승인 시각을 싣는다(PG 가 주문번호 + 원거래 결제일자로 찾는다).
 *
 * 복구는 먼저 원 결제의 취소를 **조회**한다(D04 4번). 취소·거절이면 그대로 반영하고, 불명이면 UNKNOWN 으로 두어 다음 복구가 다시 본다.
 * **못 찾음(아직 취소 아님)이면 취소를 다시 보낸다** — 전액 취소는 두 번 보내도 두 번 환불되지 않는다(두 번째는 「이미 취소」라 어댑터가 조회로
 * 확정한다). 다시 보내는 것은 복구 한도(`billing.recovery-claim-limit`)까지다 — 한도를 넘겨 수동 확인이 선 환불은 조회만 계속한다.
 */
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
                ?: return@execute null // 다른 작업자가 다시 집었다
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
        // 집고 나서 전송 기록 전에 죽었다. 아직 한 번도 안 보냈으니 첫 전송이다
        if (claimed.firstDispatchedAt == null) return cancel(claimed, clock)
        val original = originalOf(claimed)
        val found = registry.portFor(claimed.scope).findCancel(
            FindCancelRequest(claimed.scope, original.orderId, requireNotNull(original.approvedAt), claimed.amountKrw),
        )
        // 아직 취소가 아니다. 전액 취소는 두 번 환불되지 않으니 다시 보낸다(같은 claim 세대 — 전송 기록 TX 가 다시 확인한다).
        // 수동 확인이 선 환불은 사람이 PG 화면을 보는 중이라 다시 보내지 않는다 — 못 찾음을 결과 불명으로 반영해 조회만 이어 간다
        if (found == CancelLookupResult.NotFound && !claimed.requiresManualReview) return cancel(claimed, clock)
        results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, clock.instant())
    }

    // 원 승인은 SUCCEEDED 라 승인 시각이 있다(환불은 승인된 시도에만 만든다)
    private fun originalOf(refund: Refund) = requireNotNull(attempts.findById(refund.paymentAttemptId))
}

package com.heymoa.billing.application

import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 집힌(claim) 환불 하나를 실행하거나 복구한다. **TX 밖에서 부른다.** 승인([ChargeAttemptHandler])과 같은 「전송 기록 TX → PG 취소 → 결과 TX」다.
 *
 * 복구는 먼저 원 결제의 취소를 **조회**한다. 취소·거절이면 그대로 반영하고, NotFound·불명이면 재전송 기한 안일 때만 **같은 멱등키**로 다시
 * 보낸다. 보낼지는 보내기 직전에 잠근 행·[Clock] 의 지금 시각으로 다시 본다. **COMPENSATION 은 집행 대상이 아니어도 보낸다** — 이미 받은
 * 돈을 돌려주는 일이다. 그 밖의 환불은 집행 대상일 때만 보낸다.
 */
@Component
class CancelRefundHandler(
    private val refunds: RefundRepository,
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val registry: BillingProviderRegistry,
    private val results: ApplyRefundResultHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    fun cancel(claimed: Refund, clock: Clock) {
        send(claimed, clock)
    }

    fun recover(claimed: Refund, clock: Clock) {
        // 집고 나서 전송 기록 전에 죽었다. 아직 한 번도 안 보냈으니 첫 전송이다
        if (claimed.firstDispatchedAt == null) return cancel(claimed, clock)
        val found = registry.portFor(claimed.scope).findCancel(
            FindCancelRequest(claimed.scope, paymentKeyOf(claimed), claimed.amountKrw),
        )
        if (found is CancelCompleted || found is CancelRejected || !send(claimed, clock)) {
            results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, clock.instant())
        }
    }

    /** 보냈거나 다른 작업자가 다시 집었으면 true. 집행 범위·재전송 기한·정책이 막아 보내지 않았으면 false 다. */
    private fun send(claimed: Refund, clock: Clock): Boolean {
        val refundId = requireNotNull(claimed.id)
        val port = registry.portFor(claimed.scope)
        val policy = port.retryPolicy(claimed.scope)
        var blocked = false
        val dispatched = transactionTemplate.execute {
            val refund = refunds.findByIdForUpdate(refundId)
                ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == RefundStatus.PROCESSING }
                ?: return@execute null // 다른 작업자가 다시 집었다
            val now = clock.instant()
            blocked = !mayDispatch(refund) ||
                !policy.mayResend(refund.firstDispatchedAt, refund.mutationRetryDeadline, now)
            if (blocked) return@execute null
            refund.recordDispatch(now, policy.deadlineFor(now))
            refunds.save(refund)
        } ?: return !blocked
        val result = port.cancel(
            CancelRequest(
                scope = dispatched.scope,
                paymentKey = paymentKeyOf(dispatched),
                amountKrw = dispatched.amountKrw,
                reasonCode = dispatched.reasonCode,
                idempotencyKey = dispatched.idempotencyKey,
            ),
        )
        val lookup: CancelLookupResult = when (result) {
            is CancelCompleted -> result
            is CancelRejected -> result
            is CancelUnknown -> result
        }
        results.apply(refundId, claimed.claimGeneration, lookup, clock.instant())
        return true
    }

    private fun mayDispatch(refund: Refund): Boolean = refund.origin == RefundOrigin.COMPENSATION ||
        properties.enforces(requireNotNull(subscriptions.findById(refund.subscriptionId)).workspaceId)

    // 원 승인은 SUCCEEDED 라 paymentKey 가 있다(환불은 승인된 시도에만 만든다)
    private fun paymentKeyOf(refund: Refund): String =
        requireNotNull(requireNotNull(attempts.findById(refund.paymentAttemptId)).paymentKey)
}

package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 환불 결과 TX. 잠금은 **root → cycle → refund → grant** 다(승인 결과와 같은 줄, attempt 는 바꾸지 않아 잠그지 않는다).
 *
 * - 취소 완료: refund SUCCEEDED·원 cycle REFUNDED·연결된 PAID grant 가 있으면 REVOKED 를 함께 반영한다. root 는 **current_paid_cycle 이 이
 *   cycle 일 때만** ENDED/REFUNDED 로 닫는다 — 늦게 온 환불 결과가 그 사이의 새 재구독을 끝내지 않는다. 닫을 때 결과를 기다리는 갱신 cycle
 *   이 열려 있으면(외부 전액 취소의 대사처럼 미정산 시도와 겹칠 수 있다) ABANDONED, 그 결과 대기 지급은 REVOKED 로 함께 닫는다.
 * - PG 가 확정한 사실(취소·거절)은 claim 세대가 달라도 버리지 않는다. 같은 사실이 이미 반영됐으면 무효과, 어긋나면 격리한다.
 * - 결과 불명·조회 NotFound 는 이 작업자의 claim 일 때만 UNKNOWN 으로 두고 다시 볼 시각을 미룬다. UNKNOWN 을 FAILED 로 바꾸지 않는다.
 * - 공간·멤버를 읽지 않는다. 공간이 지워져도 끝까지 간다.
 */
@Component
class ApplyRefundResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val methods: PaymentMethodRepository,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: BillingMetrics,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(refundId: String, claimGeneration: Long, result: CancelLookupResult, now: Instant) {
        transactionTemplate.executeWithoutResult {
            // 잠그기 전에는 엔티티를 올리지 않고 식별자만 읽는다
            val ref = refunds.findRefById(refundId) ?: return@executeWithoutResult
            val cycleId = requireNotNull(attempts.findRefById(ref.paymentAttemptId)).cycleId
            val root = requireNotNull(subscriptions.findByIdForUpdate(ref.subscriptionId))
            val cycle = requireNotNull(cycles.findByIdForUpdate(cycleId))
            val refund = requireNotNull(refunds.findByIdForUpdate(refundId))
            withLogContext(LogContext.WORKSPACE_ID to root.workspaceId) {
                when (result) {
                    is CancelCompleted -> completed(root, cycle, refund, result, now)
                    is CancelRejected -> rejected(root, refund, result, now)
                    is CancelUnknown, CancelLookupResult.NotFound -> unknown(root, refund, claimGeneration, now)
                }
            }
        }
    }

    private fun completed(root: Subscription, cycle: Cycle, refund: Refund, result: CancelCompleted, now: Instant) {
        when (refund.status) {
            RefundStatus.SUCCEEDED -> {
                if (refund.remoteTransactionKey != result.transactionKey) contradiction(root, refund, "CANCEL_MISMATCH")
                return
            }

            RefundStatus.FAILED -> {
                contradiction(root, refund, "CANCELED_AFTER_REJECT")
                return
            }

            else -> claimIfNeeded(refund, now)
        }
        refund.succeed(result.transactionKey, now)
        refunds.save(refund)
        settleMoney(root, cycle, refund, now)
    }

    /** 거래 대사(RECONCILIATION)도 이 반영을 쓴다. 부르는 쪽이 root → cycle 을 잠근 TX 안에서 부른다. */
    internal fun settleMoney(root: Subscription, cycle: Cycle, refund: Refund, now: Instant) {
        // 늦은 승인이 닫힌 cycle 에 온 경우(ABANDONED)는 금융 사실을 cycle 에 적지 않았다
        if (cycle.status == CycleStatus.PAID) cycles.save(cycle.apply { markRefunded() })
        val grant = grants.findBySourcePaymentAttemptId(refund.paymentAttemptId)
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.also { grants.save(it.apply { revoke(now) }) }
        val ended = root.currentPaidCycleId == cycle.id && root.status == SubscriptionStatus.ACTIVE
        if (ended) {
            subscriptions.save(root.apply { end(SubscriptionClosedReason.REFUNDED) })
            // 구독이 끝났으니 결과를 기다리는 갱신 cycle 이 열려 있으면 닫고 그 결과 대기 지급을 거둔다 — 남기면 ENDED 인데 열린 cycle 의
            // 결과 대기 지급이 Pro 로 읽힌다. 그 cycle 에 늦게 승인이 와도 닫힌 cycle 이라 보상 환불로 간다
            cycles.findOpenBySubscriptionIdForUpdate(requireNotNull(root.id))?.let { open ->
                cycles.save(open.apply { abandon() })
                revokeGrace(refund.subscriptionId, requireNotNull(open.id), now)
            }
            keyDeletion.request(requireNotNull(root.id), "refunded", now)
        }
        metrics.refund(BillingMetrics.SUCCEEDED)
        // 환불 완료 알림이 이 문구·키로 읽는다(harness/rules/logging.md)
        log.info(
            "결제 환불 반영 완료: workspaceId={}, subscriptionId={}, refundId={}, attemptId={}, orderId={}, origin={}, " +
                "amountKrw={}, grantRevoked={}, rootEnded={}",
            root.workspaceId,
            root.id,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            refund.origin,
            refund.amountKrw,
            grant != null,
            ended,
        )
        val payerUserId = attempts.findById(refund.paymentAttemptId)?.paymentMethodId
            ?.let(methods::findById)?.payerUserId ?: return
        // 환불 완료 메일 의도(APP-1560). 환불을 SUCCEEDED 로 처음 반영하는 이 자리만 지나므로(대사 환불도) 환불 하나에 한 행이다.
        // 이 환불로 구독이 끝났는지는 이 TX 의 사실이라 봉투에 싣는다
        outbox.save(
            OutboxEvent.of(
                eventType = BillingOutboxEvent.PAYMENT_REFUNDED_MAIL_REQUESTED.name,
                aggregateId = requireNotNull(refund.id),
                payload = mapOf("refundId" to refund.id, "recipientUserId" to payerUserId, "proEnded" to ended),
                now = clock.instant(),
            ),
        )
        productEvents.record(
            ProductEvent(
                ProductEventName.BILLING_PAYMENT_REFUNDED,
                payerUserId,
                root.workspaceId,
                mapOf("origin" to refund.origin.name.lowercase(), "amount_krw" to refund.amountKrw),
            ),
        )
        if (ended) productEvents.record(subscriptionEnded(payerUserId, root.workspaceId, "refunded"))
    }

    private fun revokeGrace(subscriptionId: String, renewalCycleId: String, now: Instant) {
        grants.findBySource(
            subscriptionId,
            GrantSourceKind.RENEWAL_PENDING,
            EntitlementGrant.renewalPendingSourceKey(renewalCycleId),
        )
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.let { grants.save(it.apply { revoke(now) }) }
    }

    private fun rejected(root: Subscription, refund: Refund, result: CancelRejected, now: Instant) {
        when (refund.status) {
            RefundStatus.SUCCEEDED -> contradiction(root, refund, "REJECTED_AFTER_CANCEL")

            RefundStatus.FAILED -> Unit

            else -> {
                claimIfNeeded(refund, now)
                refund.reject(sanitizeProviderCode(result.code), now)
                refunds.save(refund)
                metrics.refund(BillingMetrics.REJECTED)
                // 알림이 이 문구로 읽는다(harness/rules/logging.md)
                log.warn(
                    "결제 환불 거절 격리: workspaceId={}, refundId={}, attemptId={}, orderId={}, errorCode={}",
                    root.workspaceId,
                    refund.id,
                    refund.paymentAttemptId,
                    orderIdOf(refund),
                    refund.errorCode,
                )
            }
        }
    }

    private fun unknown(root: Subscription, refund: Refund, claimGeneration: Long, now: Instant) {
        if (refund.status != RefundStatus.PROCESSING || refund.claimGeneration != claimGeneration) return
        refund.markUnknown(now + properties.recheckAfter(claimGeneration), UNKNOWN_CODE)
        if (claimGeneration >= properties.recoveryClaimLimit) refund.flagManualReview()
        refunds.save(refund)
        metrics.refund(BillingMetrics.UNKNOWN)
        // 알림이 이 문구로 읽는다(harness/rules/logging.md)
        log.warn(
            "결제 환불 결과 불명: workspaceId={}, refundId={}, attemptId={}, orderId={}, attempt={}, manualReview={}",
            root.workspaceId,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            claimGeneration,
            refund.requiresManualReview,
        )
    }

    /** 늦게 온 확정 사실을 전이표 안에서 반영한다 — UNKNOWN·PENDING 은 PROCESSING 을 거쳐서만 확정된다. */
    private fun claimIfNeeded(refund: Refund, now: Instant) {
        if (refund.status != RefundStatus.PROCESSING) refund.claim(now + properties.lease)
    }

    private fun contradiction(root: Subscription, refund: Refund, code: String) {
        refund.flagManualReview(code)
        refunds.save(refund)
        log.warn(
            "결제 환불 결과 모순 격리: workspaceId={}, refundId={}, attemptId={}, orderId={}, reason={}",
            root.workspaceId,
            refund.id,
            refund.paymentAttemptId,
            orderIdOf(refund),
            code,
        )
    }

    // 로그 줄에만 쓴다. 원 승인은 환불보다 먼저 있고 지워지지 않는다
    private fun orderIdOf(refund: Refund): String? = attempts.findById(refund.paymentAttemptId)?.orderId

    companion object {
        private const val UNKNOWN_CODE = "PG_RESULT_UNKNOWN"
    }
}

package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingRefundRequested
import com.heymoa.billing.application.dto.RequestBillingRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingRefundNotAllowedException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.RecordingSamples
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 지금 유료 기간의 결제를 전액 환불해 달라는 요청. **PG 를 부르지 않는다** — USER 환불 의도(PENDING)만 남기고 취소는 기존 환불 worker
 * ([CancelRefundHandler] → [ApplyRefundResultHandler])가 한다. 성공 TX 에서 원 cycle REFUNDED·연결 지급 REVOKED 이고, root 는 current paid
 * cycle 이 대상과 같을 때만 ENDED/REFUNDED 다(C02 — 늦은 결과가 그 사이의 새 구독을 끝내지 않는다).
 *
 * 화면이 본 승인·금액·root version 을 고정한다. 최신 청구(current paid cycle 의 승인)가 아니거나 금액·version 이 다르면 409
 * `BILLING_STATE_CHANGED`, 미정산 거래가 있으면 409 `BILLING_IN_PROGRESS`, 환불 조건(`billing.refund.*`, 정책 미정) 밖이거나 그 공간에
 * 녹음이 진행 중이면(닫히지 않은 사용 기록) 409 `BILLING_REFUND_NOT_ALLOWED` 다. 같은 requestKey 재전송은 같은 환불을 돌려준다.
 */
@Service
class RequestBillingRefundService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val grants: EntitlementGrantRepository,
    private val usage: RecordingUsageRepository,
    private val registry: BillingProviderRegistry,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: RequestBillingRefundCommand): BillingRefundRequested {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingStateChangedException()
        val subscriptionId = requireNotNull(root.id)
        val fingerprint = BillingCommandHandler.fingerprint(
            command.paymentAttemptId,
            command.amountKrw,
            command.expectedVersion,
        )
        commandHandler.replay(command.userId, subscriptionId, OPERATION, command.requestKey, fingerprint)?.let {
            return requestedOf(requireNotNull(refunds.findById(it)))
        }
        val paid = root.currentPaidCycleId?.let(attempts::findAllByCycleId)
            ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }
        if (root.version != command.expectedVersion ||
            (root.status != SubscriptionStatus.ACTIVE && root.status != SubscriptionStatus.PAST_DUE) ||
            paid == null || paid.id != command.paymentAttemptId || paid.amountKrw != command.amountKrw
        ) {
            throw BillingStateChangedException()
        }
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId) ||
            refunds.findEffectSlotByAttemptId(command.paymentAttemptId) != null
        ) {
            throw BillingInProgressException()
        }
        val now = clock.instant()
        // 무제한 기간은 예약이 0 이고 봉인 전 사용량도 0 이라 사용량 합으로는 녹음 중인 것을 못 본다. 닫힐 때까지 받지 않는다
        if (usage.existsOpenSessionByWorkspaceId(command.workspaceId) || !eligible(paid, now)) {
            throw BillingRefundNotAllowedException()
        }

        val refund = refunds.save(
            Refund.user(
                attempt = paid,
                requestedByUserId = command.userId,
                idempotencyKey = newIdempotencyKey(),
                requestContractVersion = registry.portFor(paid.scope).requestContractVersion,
                runAt = now,
            ),
        )
        val refundId = requireNotNull(refund.id)
        // 환불을 요청하면 미래 갱신을 멈춘다. 환불이 거절돼도 사용자가 요청한 갱신 중단은 남는다(12번 설계 「구매 이후의 명령」)
        if (root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd) {
            subscriptions.save(root.apply { scheduleCancel() })
        }
        commandHandler.record(
            command.userId,
            subscriptionId,
            OPERATION,
            command.requestKey,
            fingerprint,
            RESULT_KIND,
            refundId,
            now,
        )
        log.info(
            "결제 환불 요청 접수 완료: workspaceId={}, userId={}, refundId={}, attemptId={}",
            command.workspaceId,
            command.userId,
            refundId,
            paid.id,
        )
        return requestedOf(refund)
    }

    /**
     * 결제(승인 완료) 뒤 `billing.refund.window` 안이고, 그 결제 기간의 녹음이 `billing.refund.max-usage` 이하인가. 녹음은 봉인된 사용에
     * 진행 중 예약까지 더한다(녹음 중에 환불해 한도를 우회하지 않게). 갱신 결제면 승인 전 미납 유예 동안 쓴 것도 센다.
     */
    private fun eligible(paid: PaymentAttempt, now: Instant): Boolean {
        val paidAt = requireNotNull(paid.completedAt)
        if (now >= paidAt + properties.refund.window) return false
        val periodGrants = listOfNotNull(
            grants.findBySourcePaymentAttemptId(requireNotNull(paid.id)),
            grants.findBySource(
                paid.subscriptionId,
                GrantSourceKind.GRACE,
                EntitlementGrant.graceSourceKey(paid.cycleId),
            ),
        )
        val usedSamples = periodGrants.sumOf { grant ->
            usage.findPeriodByGrantId(requireNotNull(grant.id))?.let { it.usedSamples + it.reservedSamples } ?: 0
        }
        return usedSamples <= RecordingSamples.ofMillis(properties.refund.maxUsage.toMillis())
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
        private const val RESULT_KIND = "REFUND"
    }
}

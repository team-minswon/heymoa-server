package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant

/**
 * 기간이 끝난 root 하나의 갱신을 연다. **PG 를 부르지 않는다** — 다음 주기 RENEWAL cycle(예정 기간 고정)과 PENDING 승인 시도만 만들고,
 * 청구는 실행 tick 이 한다. 한 root 가 한 짧은 TX 다(잠금: root → cycle → attempt, workspace 는 잠그지 않는다 — 결과 TX 와 같은 줄).
 *
 * 잠근 뒤 다시 본다. 주기당 cycle 하나는 root 잠금(이미 OPEN cycle 이 있으면 그대로 둔다)과 `uq_billing_cycles_renewal_period` 가 지킨다.
 * 해지 예약·청구 중단(담당자 이탈·강등·공간 삭제)이면 청구 없이 기간 끝에 ENDED 로 닫는다 — 갱신을 연 뒤 중단돼 시도가 보내지지 않고
 * 닫힌 경우도 같다. 기간 끝에서 [BillingProperties.renewalOverdueAfter] 넘게 지나도록 회차를 열지 못했으면 지나간 기간을 청구하지 않도록
 * 열지 않고 같은 기간 끝 종료로 보낸다.
 */
@Component
class RenewSubscriptionHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val grants: EntitlementGrantRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 갱신을 열었거나 구독을 닫았으면 true. */
    fun renew(subscriptionId: String, now: Instant): Boolean = transactionTemplate.execute {
        val root = subscriptions.findByIdForUpdate(subscriptionId) ?: return@execute false
        if (!root.renewalDueAt(now)) return@execute false
        // 갱신이 이미 열렸다(다른 작업자가 먼저 잠갔다). 결과는 그 cycle 의 시도가 정한다
        cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)?.let { return@execute closeHalted(root, it, now) }
        val endReason = renewalEndReason(root, properties)
        if (endReason != null) return@execute expire(root, endReason, now)
        // 제때 열지 못한 갱신은 지나간 기간을 청구하게 되니 열지 않고 끝낸다. 남은 미정산은 복구·운영자가 따로 끝낸다
        if (root.renewalOverdueAt(now, properties.renewalOverdueAfter)) {
            log.warn(
                "결제 갱신 기한 초과 종료: workspaceId={}, subscriptionId={}, overdueSeconds={}",
                root.workspaceId,
                subscriptionId,
                Duration.between(requireNotNull(root.currentPeriod).end, now).seconds,
            )
            return@execute expire(root, RENEWAL_OVERDUE, now)
        }
        // 금액이 정해지지 않은 거래가 있으면 새 청구를 얹지 않고 다음 tick 에 다시 본다
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) return@execute false
        val method = methods.findActiveBySubscriptionId(subscriptionId)
            ?.takeIf { it.contractId == root.activeContractId }
            ?: return@execute expire(root, "no_method", now)
        val agreed = requireNotNull(agreedPlanOf(root, cycles))
        val cycle = cycles.save(
            Cycle.renewal(
                subscriptionId = subscriptionId,
                contractId = method.contractId,
                cycleNumber = root.allocateCycleNumber(),
                scheduledPeriod = root.nextPeriod(),
                plan = agreed,
            ),
        )
        subscriptions.save(root)
        val cycleId = requireNotNull(cycle.id)
        // 결과를 기다리는 동안 권한이 이어진다. 승인되면 PAID 가, 확정 거절이면 그 자리의 종료가 이어받는다
        grants.save(EntitlementGrant.renewalPending(subscriptionId, cycleId, requireNotNull(cycle.scheduledPeriod)))
        val attempt = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = method,
                attemptNumber = 1,
                orderId = newOrderId(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                runAt = now,
            ),
        )
        log.info(
            "결제 갱신 예약 완료: workspaceId={}, subscriptionId={}, cycleId={}, attemptId={}, periodStart={}",
            root.workspaceId,
            subscriptionId,
            cycle.id,
            attempt.id,
            cycle.scheduledPeriod?.start,
        )
        true
    } ?: false

    /**
     * 유료 기간이 막 끝났고([BillingProperties.renewalGap] 안) 갱신 회차는 아직 없지만 [renew] 가 회차를 열 구독인가 — 해지 예약·청구 중단·
     * 상품 버전 변경이 아니고, 같은 계약의 살아 있는 수단이 있고, 정해지지 않은 거래가 없다. 읽는 쪽은 이 틈을 갱신 대기(Pro)와 같게 보고,
     * 녹음 시작은 [renew] 를 그 자리에서 불러 회차를 연다. 틈이 지나도록 회차가 안 열리면 Free 다(돈을 받지 않은 권한은 끝이 있다).
     */
    fun awaitsOpening(root: Subscription, now: Instant): Boolean {
        val end = root.currentPeriod?.end ?: return false
        val subscriptionId = requireNotNull(root.id)
        return root.renewalDueAt(now) && now < end + properties.renewalGap &&
            renewalEndReason(root, properties) == null &&
            methods.findActiveBySubscriptionId(subscriptionId)?.contractId == root.activeContractId &&
            !attempts.existsUnsettledBySubscriptionId(subscriptionId)
    }

    /**
     * 갱신을 연 뒤 청구가 중단돼(담당자 이탈·강등·공간 삭제) 시도가 보내지지 않고 닫혔다. PG 거절이 아니라 미납(UNPAID)이 아니므로,
     * 그 cycle 을 ABANDONED 로 닫고 결과 대기 지급을 거둔 뒤 해지 예약과 같은 기간 끝 종료로 수렴한다. 결과가 정해지지 않은 시도·수동 확인이
     * 있으면 그 결과를 기다린다(늦게 온 승인은 닫힌 cycle 이라 보상 환불로 간다).
     */
    private fun closeHalted(root: Subscription, open: Cycle, now: Instant): Boolean {
        if (!root.cancelAtPeriodEnd && root.acceptNewGrants) return false
        val cycleId = requireNotNull(open.id)
        val tried = attempts.findAllByCycleId(cycleId)
        if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) return false
        cycles.save(open.apply { abandon() })
        grants.findBySource(
            requireNotNull(root.id),
            GrantSourceKind.RENEWAL_PENDING,
            EntitlementGrant.renewalPendingSourceKey(cycleId),
        )
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.let { grants.save(it.apply { revoke(now) }) }
        return expire(root, "canceled", now)
    }

    private fun expire(root: Subscription, reason: String, now: Instant): Boolean {
        // 끝나는 기간을 결제한 사람. 키 삭제가 수단을 내리기 전에 읽는다
        val payerUserId = root.currentPaidCycleId?.let(attempts::findAllByCycleId)
            ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }
            ?.let { methods.findById(it.paymentMethodId) }?.payerUserId
        subscriptions.save(root.apply { end(SubscriptionClosedReason.EXPIRED) })
        // 구독이 끝났으니 빌링키를 지운다(거래 기록은 남는다)
        keyDeletion.request(requireNotNull(root.id), "expired", now)
        log.info(
            "결제 구독 기간 종료 완료: workspaceId={}, subscriptionId={}, reason={}",
            root.workspaceId,
            root.id,
            reason,
        )
        payerUserId?.let { productEvents.record(subscriptionEnded(it, root.workspaceId, reason)) }
        return true
    }

    private companion object {
        const val RENEWAL_OVERDUE = "renewal_overdue"
    }
}

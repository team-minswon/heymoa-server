package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 기간이 끝난 root 하나의 갱신을 연다. **PG 를 부르지 않는다** — 다음 주기 RENEWAL cycle(예정 기간 고정)과 PENDING 승인 시도만 만들고,
 * 청구는 실행 tick 이 한다. 한 root 가 한 짧은 TX 다(잠금: root → cycle → attempt, workspace 는 잠그지 않는다 — 결과 TX 와 같은 줄).
 *
 * 잠근 뒤 다시 본다. 주기당 cycle 하나는 root 잠금(이미 OPEN cycle 이 있으면 그대로 둔다)과 `uq_billing_cycles_renewal_period` 가 지킨다.
 * 해지 예약·청구 중단(담당자 이탈·강등·공간 삭제)이면 청구 없이 기간 끝에 ENDED 로 닫는다 — 갱신을 연 뒤 중단돼 시도가 보내지지 않고
 * 닫힌 경우도 같다. 집행 대상이 아니면 아무것도 바꾸지 않는다.
 */
@Component
class RenewSubscriptionHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val contracts: ContractRepository,
    private val grants: EntitlementGrantRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 갱신을 열었거나 구독을 닫았으면 true. */
    fun renew(subscriptionId: String, now: Instant): Boolean = transactionTemplate.execute {
        val root = subscriptions.findByIdForUpdate(subscriptionId) ?: return@execute false
        if (!properties.enforces(root.workspaceId)) return@execute false
        if (root.status == SubscriptionStatus.PAST_DUE) return@execute closeUnpaid(root, now)
        if (!root.renewalDueAt(now)) return@execute false
        // 갱신이 이미 열렸다(다른 작업자가 먼저 잠갔다). 결과는 그 cycle 의 시도가 정한다
        cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)?.let { return@execute closeHalted(root, it, now) }
        val endReason = when {
            root.cancelAtPeriodEnd || !root.acceptNewGrants -> "canceled"

            // 동의한 상품 조건이 바뀌었으면 새 동의 없이 청구하지 않는다
            root.policyVersion != properties.plan.policyVersion -> "policy_changed"

            else -> null
        }
        if (endReason != null) return@execute expire(root, endReason, now)
        // 금액이 정해지지 않은 거래가 있으면 새 청구를 얹지 않고 다음 tick 에 다시 본다
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) return@execute false
        val method = methods.findActiveBySubscriptionId(subscriptionId)
            ?.takeIf { it.contractId == root.activeContractId }
            ?: return@execute expire(root, "no_method", now)
        val contract = requireNotNull(contracts.findById(method.contractId))
        val cycle = cycles.save(
            Cycle.renewal(
                subscriptionId = subscriptionId,
                contractId = method.contractId,
                cycleNumber = root.allocateCycleNumber(),
                scheduledPeriod = root.nextPeriod(),
                plan = planSnapshotOf(properties, contract.scope.testPaymentNotice),
            ),
        )
        subscriptions.save(root)
        val cycleId = requireNotNull(cycle.id)
        // 승인되면 PAID 가 먼저 읽히고, 확정 거절이면 이 유예 동안 권한이 이어진다
        grants.save(
            EntitlementGrant.grace(
                subscriptionId,
                cycleId,
                requireNotNull(cycle.scheduledPeriod).start,
                properties.pastDueGrace,
            ),
        )
        val attempt = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = method,
                attemptNumber = 1,
                orderId = newOrderId(),
                idempotencyKey = newIdempotencyKey(),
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
     * 미납 유예(그 cycle 의 GRACE 지급 끝)가 끝났다. 갱신 cycle 에 확정 실패만 있으면 ABANDONED 로 닫고 구독을 ENDED/UNPAID 로 둔다(유예 지급은 끝 시각으로 저절로
     * 만료된다). 결과가 정해지지 않은 시도·수동 확인이 있으면 닫지 않고 복구 경로가 확정하기를 기다린다.
     */
    private fun closeUnpaid(root: Subscription, now: Instant): Boolean {
        val subscriptionId = requireNotNull(root.id)
        val open = cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)
        // 유예 끝은 그 cycle 에 저장한 GRACE 지급의 끝이다 — 설정이 바뀌어도 권한 만료와 같은 시각에 닫는다
        val graceEnd = open?.let {
            grants.findBySource(
                subscriptionId,
                GrantSourceKind.GRACE,
                EntitlementGrant.graceSourceKey(requireNotNull(it.id)),
            )
        }?.endsAt ?: (requireNotNull(root.currentPeriod).end + properties.pastDueGrace)
        if (now < graceEnd) return false
        if (open != null) {
            val tried = attempts.findAllByCycleId(requireNotNull(open.id))
            if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) return false
            cycles.save(open.apply { abandon() })
        }
        subscriptions.save(root.apply { end(SubscriptionClosedReason.UNPAID) })
        keyDeletion.request(requireNotNull(root.id), "unpaid", now)
        log.info(
            "결제 미납 구독 종료 완료: workspaceId={}, subscriptionId={}, cycleId={}",
            root.workspaceId,
            root.id,
            open?.id,
        )
        return true
    }

    /**
     * 갱신을 연 뒤 청구가 중단돼(담당자 이탈·강등·공간 삭제) 시도가 보내지지 않고 닫혔다. 거절이 아니라 미납(PAST_DUE)으로 가지 않으므로,
     * 그 cycle 을 ABANDONED 로 닫고 유예 지급을 거둔 뒤 해지 예약과 같은 기간 끝 종료로 수렴한다. 결과가 정해지지 않은 시도·수동 확인이
     * 있으면 그 결과를 기다린다(늦게 온 승인은 닫힌 cycle 이라 보상 환불로 간다).
     */
    private fun closeHalted(root: Subscription, open: Cycle, now: Instant): Boolean {
        if (!root.cancelAtPeriodEnd && root.acceptNewGrants) return false
        val cycleId = requireNotNull(open.id)
        val tried = attempts.findAllByCycleId(cycleId)
        if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) return false
        cycles.save(open.apply { abandon() })
        grants.findBySource(requireNotNull(root.id), GrantSourceKind.GRACE, EntitlementGrant.graceSourceKey(cycleId))
            ?.takeIf { it.status == GrantStatus.ACTIVE }
            ?.let { grants.save(it.apply { revoke(now) }) }
        return expire(root, "canceled", now)
    }

    private fun expire(root: Subscription, reason: String, now: Instant): Boolean {
        subscriptions.save(root.apply { end(SubscriptionClosedReason.EXPIRED) })
        // 구독이 끝났으니 빌링키를 지운다(거래 기록은 남는다)
        keyDeletion.request(requireNotNull(root.id), "expired", now)
        log.info(
            "결제 구독 기간 종료 완료: workspaceId={}, subscriptionId={}, reason={}",
            root.workspaceId,
            root.id,
            reason,
        )
        return true
    }
}

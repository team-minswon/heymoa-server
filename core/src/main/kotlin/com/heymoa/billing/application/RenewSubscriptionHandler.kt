package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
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
 *
 * 미납 유예(PAST_DUE, APP-1623)가 끝난 root 는 열린 갱신 cycle 의 시도가 모두 확정 실패(수동 확인 없음)일 때 cycle ABANDONED·결과 대기 지급
 * 회수·ENDED/UNPAID 로 닫고 ADMIN 마다 종료 알림을 남긴다. 결과를 모르는 시도가 있으면 조회 복구의 확정을 기다린다.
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
    private val members: WorkspaceMemberRepository,
    private val workspaces: WorkspaceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 갱신을 열었거나 구독을 닫았으면 true. */
    fun renew(subscriptionId: String, now: Instant): Boolean = transactionTemplate.execute {
        val root = subscriptions.findByIdForUpdate(subscriptionId) ?: return@execute false
        if (root.status == SubscriptionStatus.PAST_DUE) {
            return@execute if (root.autoRetryDueAt(now)) retryPastDue(root, now) else closeUnpaid(root, now)
        }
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
        // 결과를 기다리는 동안 권한이 이어진다. 승인되면 PAID 가 이어받고, 확정 거절이면 미납 유예가 끝날 때 회수한다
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
        grants.revokeRenewalPending(requireNotNull(root.id), cycleId, now)
        return expire(root, "canceled", now)
    }

    /**
     * 미납 유예 중 예약된 자동 재시도(APP-1629)의 시각이 됐다. root 를 잠근 채 다시 보고 같은 갱신 회차에 새 승인 시도를 만든다(청구는 실행
     * tick). 열린 갱신 회차가 없거나, 청구가 중단됐거나, 수동 확인이 걸렸거나, 같은 계약의 ACTIVE 수단이 없으면 보내지 않고 예약을 지운다.
     * 결과를 모르거나 처리 중인 시도가 있으면(새 카드 청구가 먼저 나갔다) 새로 얹지 않고 예약을 지운다 — 그 결과가 거절이면 거절 반영이 다시
     * 예약한다. 늦게 깨어 유예가 끝났으면 여기 오지 않고 미납 종료로 간다([Subscription.autoRetryDueAt]).
     */
    private fun retryPastDue(root: Subscription, now: Instant): Boolean {
        val subscriptionId = requireNotNull(root.id)
        val open = cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)
        val tried = open?.let { attempts.findAllByCycleId(requireNotNull(it.id)) }.orEmpty()
        val method = methods.findActiveBySubscriptionId(subscriptionId)?.takeIf {
            it.contractId == root.activeContractId
        }
        val skip = when {
            open == null -> "cycle_closed"
            root.cancelAtPeriodEnd || !root.acceptNewGrants -> "charges_halted"
            tried.any { it.requiresManualReview } -> "manual_review"
            tried.any { it.status != AttemptStatus.FAILED } -> "slot_taken"
            method == null -> "no_method"
            else -> null
        }
        root.clearAutoRetry()
        subscriptions.save(root)
        if (skip != null || open == null || method == null) {
            log.info(
                "결제 갱신 자동 재시도 건너뜀: workspaceId={}, subscriptionId={}, reason={}",
                root.workspaceId,
                subscriptionId,
                skip,
            )
            return true
        }
        val attempt = attempts.save(
            PaymentAttempt.prepare(
                cycle = open,
                method = method,
                attemptNumber = (tried.maxOfOrNull { it.attemptNumber } ?: 0) + 1,
                orderId = newOrderId(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                runAt = now,
            ),
        )
        log.info(
            "결제 갱신 자동 재시도 예약 실행 완료: workspaceId={}, subscriptionId={}, cycleId={}, attemptId={}, attempt={}",
            root.workspaceId,
            subscriptionId,
            open.id,
            attempt.id,
            root.autoRetries,
        )
        return true
    }

    /** 유예가 끝났고 열린 갱신 cycle 에 결과를 모르는 시도·수동 확인이 없으면 미납 종료로 닫는다. */
    private fun closeUnpaid(root: Subscription, now: Instant): Boolean {
        if (!root.pastDueExpiredAt(now)) return false
        val open = cycles.findOpenBySubscriptionIdForUpdate(requireNotNull(root.id))
        if (open != null && hasUnsettled(open)) return false
        endPastDue(root, SubscriptionClosedReason.UNPAID, now)
        notifyEndedUnpaid(root.workspaceId, open?.id ?: requireNotNull(root.id))
        return true
    }

    /** 열린 갱신 cycle 에 결과를 모르는 시도(PENDING·PROCESSING·UNKNOWN)나 수동 확인이 있는가. 미납 종료·해지가 같은 규칙으로 본다. */
    fun hasUnsettled(open: Cycle): Boolean = attempts.findAllByCycleId(requireNotNull(open.id))
        .any { it.status != AttemptStatus.FAILED || it.requiresManualReview }

    /**
     * 미납 유예 중인 root 를 그 자리에서 끝낸다 — 유예 끝(UNPAID)과 해지 명령(EXPIRED)이 부른다. root 를 잠근 TX 안에서 부르고, 열린 갱신 cycle 을
     * ABANDONED 로 닫고 결과 대기 지급을 거둔 뒤 빌링키 삭제 의도를 남긴다. 결과를 모르는 시도가 없는지는 부르는 쪽이 먼저 본다([hasUnsettled]).
     */
    fun endPastDue(root: Subscription, reason: SubscriptionClosedReason, now: Instant) {
        check(root.status == SubscriptionStatus.PAST_DUE) { "미납 유예 중인 구독이 아닙니다: subscriptionId=${root.id}" }
        val subscriptionId = requireNotNull(root.id)
        val payerUserId = payerOf(root)
        cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)?.let { open ->
            cycles.save(open.apply { abandon() })
            grants.revokeRenewalPending(subscriptionId, requireNotNull(open.id), now)
        }
        subscriptions.save(root.apply { end(reason) })
        val label = if (reason == SubscriptionClosedReason.UNPAID) "unpaid" else "canceled"
        keyDeletion.request(subscriptionId, label, now)
        log.info(
            "결제 구독 미납 종료 완료: workspaceId={}, subscriptionId={}, reason={}",
            root.workspaceId,
            subscriptionId,
            label,
        )
        payerUserId?.let { productEvents.record(subscriptionEnded(it, root.workspaceId, label)) }
    }

    /**
     * 그 시점의 ADMIN 마다 앱 안 알림 하나(APP-1560). 알림 디스패처가 동기 리스너라 이 TX 안에서 행이 생기고, 던지면 종료 전체가 롤백돼 다음 tick 이
     * 다시 닫는다 — 「끝났는데 알림 없음」·「알림만 있음」이 둘 다 없다. 중복 방지 키는 닫힌 회차 id 다.
     */
    private fun notifyEndedUnpaid(workspaceId: String, cycleId: String) {
        val workspaceName = workspaces.findById(workspaceId)?.name
        members.findAllByWorkspaceId(workspaceId).filter { it.role == WorkspaceMemberRole.ADMIN }.forEach {
            eventPublisher.publishEvent(
                NotificationRequested(
                    kind = ENDED_UNPAID_NOTIFICATION,
                    recipientUserId = it.userId,
                    resourceId = cycleId,
                    payload = mapOf("workspaceId" to workspaceId, "workspaceName" to workspaceName),
                    workspaceId = workspaceId,
                ),
            )
        }
    }

    /** 끝나는 기간을 결제한 사람. 키 삭제가 수단을 내리기 전에 읽는다. */
    private fun payerOf(root: Subscription): String? = root.currentPaidCycleId?.let(attempts::findAllByCycleId)
        ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }
        ?.let { methods.findById(it.paymentMethodId) }?.payerUserId

    private fun expire(root: Subscription, reason: String, now: Instant): Boolean {
        val payerUserId = payerOf(root)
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

        /** 알림 정책 표(`NotificationKind`)의 이름. billing 은 알림 도메인을 import 하지 않는다. */
        const val ENDED_UNPAID_NOTIFICATION = "SUBSCRIPTION_ENDED_UNPAID"
    }
}

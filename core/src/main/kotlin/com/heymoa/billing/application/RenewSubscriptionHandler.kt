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

    fun renew(subscriptionId: String, now: Instant): Boolean = transactionTemplate.execute {
        val root = subscriptions.findByIdForUpdate(subscriptionId) ?: return@execute false
        if (root.status == SubscriptionStatus.PAST_DUE) {
            return@execute if (root.autoRetryDueAt(now)) retryPastDue(root, now) else closeUnpaid(root, now)
        }
        if (!root.renewalDueAt(now)) return@execute false
        cycles.findOpenBySubscriptionIdForUpdate(subscriptionId)?.let { return@execute closeHalted(root, it, now) }
        val endReason = renewalEndReason(root, properties)
        if (endReason != null) return@execute expire(root, endReason, now)
        if (root.renewalOverdueAt(now, properties.renewalOverdueAfter)) {
            log.warn(
                "결제 갱신 기한 초과 종료: workspaceId={}, subscriptionId={}, overdueSeconds={}",
                root.workspaceId,
                subscriptionId,
                Duration.between(requireNotNull(root.currentPeriod).end, now).seconds,
            )
            return@execute expire(root, RENEWAL_OVERDUE, now)
        }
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

    fun awaitsOpening(root: Subscription, now: Instant): Boolean {
        val end = root.currentPeriod?.end ?: return false
        val subscriptionId = requireNotNull(root.id)
        return root.renewalDueAt(now) && now < end + properties.renewalGap &&
            renewalEndReason(root, properties) == null &&
            methods.findActiveBySubscriptionId(subscriptionId)?.contractId == root.activeContractId &&
            !attempts.existsUnsettledBySubscriptionId(subscriptionId)
    }

    private fun closeHalted(root: Subscription, open: Cycle, now: Instant): Boolean {
        if (!root.cancelAtPeriodEnd && root.acceptNewGrants) return false
        val cycleId = requireNotNull(open.id)
        val tried = attempts.findAllByCycleId(cycleId)
        if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) return false
        cycles.save(open.apply { abandon() })
        grants.revokeRenewalPending(requireNotNull(root.id), cycleId, now)
        return expire(root, "canceled", now)
    }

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

    private fun closeUnpaid(root: Subscription, now: Instant): Boolean {
        if (!root.pastDueExpiredAt(now)) return false
        val open = cycles.findOpenBySubscriptionIdForUpdate(requireNotNull(root.id))
        if (open != null && hasUnsettled(open)) return false
        endPastDue(root, SubscriptionClosedReason.UNPAID, now)
        notifyEndedUnpaid(root.workspaceId, open?.id ?: requireNotNull(root.id))
        return true
    }

    fun hasUnsettled(open: Cycle): Boolean = attempts.findAllByCycleId(requireNotNull(open.id))
        .any { it.status != AttemptStatus.FAILED || it.requiresManualReview }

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

    private fun payerOf(root: Subscription): String? = root.currentPaidCycleId?.let(attempts::findAllByCycleId)
        ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }
        ?.let { methods.findById(it.paymentMethodId) }?.payerUserId

    private fun expire(root: Subscription, reason: String, now: Instant): Boolean {
        val payerUserId = payerOf(root)
        subscriptions.save(root.apply { end(SubscriptionClosedReason.EXPIRED) })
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

        const val ENDED_UNPAID_NOTIFICATION = "SUBSCRIPTION_ENDED_UNPAID"
    }
}

package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

@Component
class ApplyChargeResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val refunds: RefundRepository,
    private val methods: PaymentMethodRepository,
    private val remoteTransactions: TransactionCollectionRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val members: WorkspaceMemberRepository,
    private val workspaces: WorkspaceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: BillingMetrics,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(
        attemptId: String,
        claimGeneration: Long,
        result: ChargeLookupResult,
        now: Instant,
        requireCurrentClaim: Boolean = false,
    ) {
        transactionTemplate.executeWithoutResult {
            val ref = attempts.findRefById(attemptId) ?: return@executeWithoutResult
            val root = requireNotNull(subscriptions.findByIdForUpdate(ref.subscriptionId))
            val cycle = requireNotNull(cycles.findByIdForUpdate(ref.cycleId))
            val attempt = requireNotNull(attempts.findByIdForUpdate(attemptId))
            if (requireCurrentClaim &&
                (attempt.status != AttemptStatus.PROCESSING || attempt.claimGeneration != claimGeneration)
            ) {
                log.info("결제 승인 결과 무시: attemptId={}, attempt={}, reason={}", attemptId, claimGeneration, SUPERSEDED)
                return@executeWithoutResult
            }
            withLogContext(LogContext.WORKSPACE_ID to root.workspaceId) {
                when (result) {
                    is ChargeApproved -> approved(root, cycle, attempt, result, now)
                    is ChargeDeclined -> declined(root, cycle, attempt, result, now)
                    is ChargeUnknown -> unknown(root, attempt, claimGeneration, UNKNOWN_CODE, now)
                    ChargeLookupResult.NotFound -> unknown(root, attempt, claimGeneration, NOT_FOUND_CODE, now)
                }
            }
        }
    }

    private fun approved(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeApproved,
        now: Instant,
    ) {
        when (attempt.status) {
            AttemptStatus.SUCCEEDED -> {
                if (attempt.paymentKey != result.paymentKey) {
                    log.warn(
                        "결제 이중 승인 의심: workspaceId={}, attemptId={}, orderId={}, reason=APPROVAL_MISMATCH",
                        root.workspaceId,
                        attempt.id,
                        attempt.orderId,
                    )
                    contradiction(root, attempt, "APPROVAL_MISMATCH")
                } else if (result.amountKrw != attempt.amountKrw) {
                    contradiction(root, attempt, "AMOUNT_MISMATCH")
                } else if (attempt.recordReceiptUrl(result.receiptUrl)) {
                    attempts.save(attempt)
                }
                return
            }

            AttemptStatus.FAILED -> {
                approvedAfterDecline(root, cycle, attempt, result, now)
                return
            }

            else -> settle(attempt, now)
        }
        if (cycle.kind == CycleKind.RENEWAL && (attempt.netCancelRequestedAt != null || result.canceled) &&
            result.amountKrw == attempt.amountKrw && !result.partiallyCanceled
        ) {
            attempt.fail(NET_CANCELED, now)
            attempts.save(attempt)
            val reason = if (result.canceled) CANCELED_AT_PG else NET_CANCEL_REQUESTED
            approvedAfterDecline(root, cycle, attempt, result, now, reason)
            if (cycle.status ==
                CycleStatus.OPEN
            ) {
                rechargeOrClose(root, cycle, attempt, ChargeDeclined(NET_CANCELED), now)
            }
            return
        }
        attempt.succeed(result.paymentKey, result.approvedAt, now, result.receiptUrl)
        metrics.charge(BillingMetrics.APPROVED)
        val renewal = cycle.kind == CycleKind.RENEWAL
        val period = if (renewal) {
            requireNotNull(
                cycle.scheduledPeriod,
            )
        } else {
            BillingAnchor.firstPeriod(result.approvedAt)
        }
        val reason = withholdReason(root, cycle, attempt, result, period)
        if (cycle.status == CycleStatus.OPEN) cycles.save(cycle.apply { markPaid(period) })
        if (reason != null && reason in ISOLATED) {
            attempt.flagManualReview(reason.uppercase())
            attempts.save(attempt)
            log.warn("결제 승인 권한 반영 보류: attemptId={}, cycleId={}, reason={}", attempt.id, cycle.id, reason)
            return
        }
        if (reason != null) {
            attempt.requireCompensation()
            val saved = attempts.save(attempt)
            val refund = compensate(saved, reason, now)
            log.warn(
                "결제 승인 권한 반영 보류: attemptId={}, cycleId={}, reason={}, refundId={}",
                attempt.id,
                cycle.id,
                reason,
                refund.id,
            )
            return
        }
        attempts.save(attempt)
        val cycleId = requireNotNull(cycle.id)
        val plan = cycle.planSnapshot
        if (renewal) {
            root.renew(period, cycleId)
        } else {
            root.activate(plan.planCode, plan.policyVersion, BillingAnchor.of(result.approvedAt), period, cycleId)
        }
        subscriptions.save(root)
        grants.save(
            EntitlementGrant.paid(
                requireNotNull(root.id),
                requireNotNull(attempt.id),
                period,
                plan.recordingAllowanceMinutes?.times(MS_PER_MINUTE),
                plan.policyVersion,
            ),
        )
        announceApproved(root, cycle, attempt, period)
    }

    private fun approvedAfterDecline(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeApproved,
        now: Instant,
        reason: String = if (result.canceled) CANCELED_AT_PG else APPROVED_AFTER_DECLINE,
    ) {
        val recorded = attempt.paymentKey
        when {
            result.amountKrw != attempt.amountKrw -> contradiction(root, attempt, "AMOUNT_MISMATCH")

            result.partiallyCanceled -> contradiction(root, attempt, "PARTIALLY_CANCELED")

            recorded != null && recorded != result.paymentKey -> {
                log.warn(
                    "결제 이중 승인 의심: workspaceId={}, attemptId={}, orderId={}, reason=APPROVAL_MISMATCH",
                    root.workspaceId,
                    attempt.id,
                    attempt.orderId,
                )
                contradiction(root, attempt, "APPROVAL_MISMATCH")
            }

            recorded != null -> Unit

            else -> {
                val saved = attempts.save(
                    attempt.apply {
                        recordApprovalAfterDecline(result.paymentKey, result.approvedAt)
                    },
                )
                if (refunds.findLatestByAttemptId(requireNotNull(saved.id)) != null) return
                val refund = refunds.save(
                    Refund.compensation(saved, newIdempotencyKey(), reason.uppercase(), now),
                )
                log.warn(
                    "결제 승인 권한 반영 보류: attemptId={}, cycleId={}, reason={}, refundId={}",
                    attempt.id,
                    cycle.id,
                    reason,
                    refund.id,
                )
            }
        }
    }

    private fun withholdReason(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeApproved,
        period: BillingPeriod,
    ): String? {
        val renewal = cycle.kind == CycleKind.RENEWAL
        return when {
            result.amountKrw != attempt.amountKrw -> "amount_mismatch"

            attempt.netCancelRequestedAt != null && result.partiallyCanceled -> "partially_canceled"

            result.canceled -> CANCELED_AT_PG

            attempt.netCancelRequestedAt != null -> NET_CANCEL_REQUESTED

            root.chargeGeneration != attempt.chargeGenerationSnapshot || !root.acceptNewGrants -> "charges_halted"

            cycle.status != CycleStatus.OPEN -> "cycle_closed"

            renewal && !continuesInto(root, period) -> "period_moved"

            !renewal && root.status != SubscriptionStatus.FREE && root.status != SubscriptionStatus.ENDED ->
                "already_active"

            else -> null
        }
    }

    private fun announceApproved(root: Subscription, cycle: Cycle, attempt: PaymentAttempt, period: BillingPeriod) {
        val payerUserId = methods.findById(attempt.paymentMethodId)?.payerUserId
        log.info(
            "결제 승인 반영 완료: workspaceId={}, userId={}, attemptId={}, cycleId={}, kind={}, amountKrw={}, periodEnd={}",
            root.workspaceId,
            payerUserId,
            attempt.id,
            cycle.id,
            cycle.kind,
            attempt.amountKrw,
            period.end,
        )
        payerUserId?.let {
            outbox.save(
                OutboxEvent.of(
                    eventType = BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name,
                    aggregateId = requireNotNull(attempt.id),
                    payload = mapOf("attemptId" to attempt.id, "recipientUserId" to it),
                    now = clock.instant(),
                ),
            )
            productEvents.record(
                ProductEvent(
                    ProductEventName.BILLING_PAYMENT_APPROVED,
                    it,
                    root.workspaceId,
                    mapOf("kind" to cycle.kind.name.lowercase(), "amount_krw" to attempt.amountKrw),
                ),
            )
        }
    }

    private fun continuesInto(root: Subscription, period: BillingPeriod): Boolean =
        (root.status == SubscriptionStatus.ACTIVE || root.status == SubscriptionStatus.PAST_DUE) &&
            root.currentPeriod?.end == period.start

    private fun compensate(attempt: PaymentAttempt, reason: String, now: Instant): Refund =
        refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id)) ?: refunds.save(
            Refund.compensation(
                attempt = attempt,
                idempotencyKey = newIdempotencyKey(),
                reasonCode = reason.uppercase(),
                runAt = now,
            ),
        )

    private fun declined(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ) {
        when (attempt.status) {
            AttemptStatus.SUCCEEDED -> contradiction(root, attempt, "DECLINED_AFTER_APPROVAL")

            AttemptStatus.FAILED -> Unit

            else -> {
                val toldPending =
                    attempt.errorCode in PENDING_CODES || result.code == ResolveChargeAttemptService.NOT_APPROVED_CODE
                settle(attempt, now)
                attempt.fail(sanitizeProviderCode(result.code), now)
                attempts.save(attempt)
                metrics.charge(BillingMetrics.DECLINED)
                log.info(
                    "결제 거절 반영 완료: workspaceId={}, attemptId={}, orderId={}, errorCode={}",
                    root.workspaceId,
                    attempt.id,
                    attempt.orderId,
                    attempt.errorCode,
                )
                methods.findById(attempt.paymentMethodId)?.let {
                    productEvents.record(
                        ProductEvent(
                            ProductEventName.BILLING_PAYMENT_DECLINED,
                            it.payerUserId,
                            root.workspaceId,
                            mapOf("kind" to cycle.kind.name.lowercase(), "reason" to declineReason(result)),
                        ),
                    )
                    if (toldPending && cycle.kind == CycleKind.PURCHASE) {
                        outbox.save(
                            OutboxEvent.of(
                                eventType = BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name,
                                aggregateId = requireNotNull(attempt.id),
                                payload = mapOf("attemptId" to attempt.id, "recipientUserId" to it.payerUserId),
                                now = clock.instant(),
                            ),
                        )
                    }
                }
                if (cycle.status != CycleStatus.OPEN) return
                if (cycle.kind == CycleKind.RENEWAL && result.code == ChargeAttemptHandler.NET_CANCEL_NOT_FOUND) {
                    rechargeOrClose(root, cycle, attempt, result, now)
                } else {
                    closeDeclined(root, cycle, attempt, result, now)
                }
            }
        }
    }

    private fun rechargeOrClose(
        root: Subscription,
        cycle: Cycle,
        closed: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ) {
        val recharged = attempts.findAllByCycleId(requireNotNull(cycle.id))
            .any { it.id != closed.id && it.errorCode in UNSETTLED_CLOSES }
        if (recharged) {
            closeDeclined(root, cycle, closed, result.copy(retryable = true), now)
        } else if (!continuesInto(root, requireNotNull(cycle.scheduledPeriod)) ||
            !chargeAgain(root, cycle, closed, now, newerOnly = false)
        ) {
            closeDeclined(root, cycle, closed, result, now)
        }
    }

    private fun declineReason(result: ChargeDeclined) = when {
        result.code == ChargeAttemptHandler.NO_ACTIVE_METHOD -> "no_method"
        result.code == ResolveChargeAttemptService.NOT_APPROVED_CODE -> "operator"
        result.code == ChargeAttemptHandler.NET_CANCEL_NOT_FOUND -> "not_found"
        result.keyMissing -> "key_missing"
        else -> "card"
    }

    private fun closeDeclined(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ) {
        val subscriptionId = requireNotNull(root.id)
        val cycleId = requireNotNull(cycle.id)
        val renewal = cycle.kind == CycleKind.RENEWAL
        val pastDue = renewal && continuesInto(root, requireNotNull(cycle.scheduledPeriod))
        var retrying = false
        if (!pastDue) {
            cycles.save(cycle.apply { abandon() })
            if (renewal) grants.revokeRenewalPending(subscriptionId, cycleId, now)
        } else {
            val firstDecline = root.status == SubscriptionStatus.ACTIVE
            if (firstDecline) root.markPastDue(now + properties.pastDueGrace)
            val handedOver = chargeAgain(root, cycle, attempt, now, newerOnly = true)
            retrying = !handedOver && scheduleAutoRetry(root, attempt, result, now)
            if (!retrying) root.clearAutoRetry()
            subscriptions.save(root)
            if (firstDecline) notifyDeclined(root, cycleId, autoRetry = retrying)
        }
        if (!retrying) {
            val active = methods.findActiveBySubscriptionId(subscriptionId)
            if (active != null && active.id != attempt.paymentMethodId) {
                keyDeletion.requestFor(subscriptionId, attempt.paymentMethodId, "declined", now)
            } else {
                keyDeletion.request(subscriptionId, "declined", now)
            }
        }
        log.info(
            "결제 거절 회차 반영 완료: workspaceId={}, subscriptionId={}, cycleId={}, kind={}, attemptId={}, pastDueEndsAt={}",
            root.workspaceId,
            subscriptionId,
            cycleId,
            cycle.kind,
            attempt.id,
            root.pastDueEndsAt,
        )
        if (retrying) {
            log.info(
                "결제 갱신 자동 재시도 예약 완료: workspaceId={}, subscriptionId={}, cycleId={}, attempt={}, runAt={}",
                root.workspaceId,
                subscriptionId,
                cycleId,
                root.autoRetries,
                root.autoRetryAt,
            )
        }
    }

    private fun scheduleAutoRetry(
        root: Subscription,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ): Boolean {
        if (!result.retryable || root.haltedSince(attempt.chargeGenerationSnapshot)) return false
        if (root.cancelAtPeriodEnd) return false
        if (root.autoRetries >= properties.renewalRetries) return false
        val at = now + properties.renewalRetryInterval
        val endsAt = root.pastDueEndsAt ?: return false
        if (at >= endsAt) return false
        root.scheduleAutoRetry(at)
        return true
    }

    private fun chargeAgain(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        now: Instant,
        newerOnly: Boolean,
    ): Boolean {
        val method = methods.findActiveBySubscriptionId(requireNotNull(root.id))
            ?.takeIf { (!newerOnly || it.id != attempt.paymentMethodId) && it.contractId == root.activeContractId }
            ?: return false
        if (root.cancelAtPeriodEnd || !root.acceptNewGrants) return false
        val tried = attempts.findAllByCycleId(requireNotNull(cycle.id))
        if (tried.any { it.requiresManualReview || (it.id != attempt.id && it.status.holdsEffectSlot) }) return false
        val next = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = method,
                attemptNumber = (tried.maxOfOrNull { it.attemptNumber } ?: 0) + 1,
                orderId = newOrderId(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                runAt = now,
            ),
        )
        if (newerOnly) {
            log.info(
                "결제 갱신 새 카드 청구 예약 완료: workspaceId={}, cycleId={}, attemptId={}, declinedAttemptId={}",
                root.workspaceId,
                cycle.id,
                next.id,
                attempt.id,
            )
        } else {
            log.info(
                "결제 갱신 재청구 예약 완료: workspaceId={}, cycleId={}, attemptId={}, closedAttemptId={}, reason={}",
                root.workspaceId,
                cycle.id,
                next.id,
                attempt.id,
                attempt.errorCode,
            )
        }
        return true
    }

    private fun notifyDeclined(root: Subscription, cycleId: String, autoRetry: Boolean) {
        val workspaceName = workspaces.findById(root.workspaceId)?.name
        members.findAllByWorkspaceId(root.workspaceId).filter { it.role == WorkspaceMemberRole.ADMIN }.forEach {
            eventPublisher.publishEvent(
                NotificationRequested(
                    kind = PAYMENT_DECLINED_NOTIFICATION,
                    recipientUserId = it.userId,
                    resourceId = cycleId,
                    payload = mapOf(
                        "workspaceId" to root.workspaceId,
                        "workspaceName" to workspaceName,
                        "autoRetry" to autoRetry,
                    ),
                    workspaceId = root.workspaceId,
                ),
            )
            outbox.save(
                OutboxEvent.of(
                    eventType = BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name,
                    aggregateId = cycleId,
                    payload = mapOf("cycleId" to cycleId, "recipientUserId" to it.userId),
                    now = clock.instant(),
                ),
            )
        }
    }

    private fun unknown(
        root: Subscription,
        attempt: PaymentAttempt,
        claimGeneration: Long,
        code: String,
        now: Instant,
    ) {
        if (attempt.status != AttemptStatus.PROCESSING || attempt.claimGeneration != claimGeneration) return
        val firstUnknown = attempt.errorCode !in PENDING_CODES
        val dispatchedAt = attempt.firstDispatchedAt ?: now
        val lookupsEnded = now >= dispatchedAt + properties.netCancelWindow
        val next = when {
            lookupsEnded -> null
            firstUnknown -> now
            else -> properties.nextChargeLookupAt(dispatchedAt, now, fast = code == NOT_FOUND_CODE)
        }
        attempt.markUnknown(next, code)
        if (lookupsEnded) attempt.flagManualReview()
        attempts.save(attempt)
        if (firstUnknown) {
            metrics.charge(BillingMetrics.UNKNOWN)
            log.warn(
                "결제 승인 결과 불명: workspaceId={}, attemptId={}, orderId={}, attempt={}, manualReview={}, reason={}",
                root.workspaceId,
                attempt.id,
                attempt.orderId,
                claimGeneration,
                attempt.requiresManualReview,
                code,
            )
        }
        if (lookupsEnded) log.warn("결제 승인 자동 확인 종료: attemptId={}, reason={}", attempt.id, code)
    }

    private fun settle(attempt: PaymentAttempt, now: Instant) {
        if (attempt.status != AttemptStatus.PROCESSING) attempt.claim(now + properties.lease)
        if (attempt.requiresManualReview && !remoteTransactions.existsContradictionFor(requireNotNull(attempt.id))) {
            attempt.clearManualReview()
        }
    }

    private fun contradiction(root: Subscription, attempt: PaymentAttempt, code: String) {
        attempt.flagManualReview(code)
        attempts.save(attempt)
        if (root.autoRetryAt != null) subscriptions.save(root.apply { clearAutoRetry() })
        log.warn(
            "결제 결과 모순 격리: workspaceId={}, attemptId={}, orderId={}, reason={}",
            root.workspaceId,
            attempt.id,
            attempt.orderId,
            code,
        )
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L

        const val UNKNOWN_CODE = "PG_RESULT_UNKNOWN"

        const val NOT_FOUND_CODE = "PG_NOT_FOUND"

        private val PENDING_CODES = setOf(UNKNOWN_CODE, NOT_FOUND_CODE)

        private val ISOLATED = setOf("amount_mismatch", "partially_canceled")

        const val SUPERSEDED = "claim_superseded"

        const val APPROVED_AFTER_DECLINE = "approved_after_decline"

        const val NET_CANCELED = "NET_CANCELED"

        private const val CANCELED_AT_PG = "canceled_at_pg"

        private const val NET_CANCEL_REQUESTED = "net_cancel_requested"

        private val UNSETTLED_CLOSES = setOf(ChargeAttemptHandler.NET_CANCEL_NOT_FOUND, NET_CANCELED)

        private const val PAYMENT_DECLINED_NOTIFICATION = "SUBSCRIPTION_PAYMENT_DECLINED"
    }
}

package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.RemoteApplyCode.ALREADY_SETTLED
import com.heymoa.billing.domain.RemoteApplyCode.APPLY_CONTRADICTION
import com.heymoa.billing.domain.RemoteApplyCode.EFFECT_APPLIED
import com.heymoa.billing.domain.RemoteApplyCode.LOOKUP_EXHAUSTED
import com.heymoa.billing.domain.RemoteApplyCode.LOOKUP_MISMATCH
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

@Component
class ApplyRemoteTransactionsHandler(
    private val repository: TransactionCollectionRepository,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val registry: BillingProviderRegistry,
    private val charges: ApplyChargeResultHandler,
    private val refundResults: ApplyRefundResultHandler,
    private val properties: BillingCollectionProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun applyDue(clock: Clock): Int {
        val now = clock.instant()
        return repository.claimApplicable(now, now + properties.lease, properties.applyBatchSize).count { claim ->
            runCatching { apply(claim, clock) }
                .onFailure {
                    log.warn("거래 대사 적용 실패: remoteTransactionId={}, exception={}", claim.id, it.javaClass.simpleName)
                }
                .isSuccess
        }
    }

    private fun apply(claim: ApplyClaim, clock: Clock) {
        if (claim.claimGeneration >
            properties.applyLookupLimit
        ) {
            return finish(claim, clock) { _, _ -> exhausted(claim) }
        }
        val attempt = requireNotNull(attempts.findById(claim.attempt.attemptId))
        when (claim.reason) {
            RemoteTransactionReason.UNKNOWN_APPROVAL -> applyApproval(claim, attempt, clock)
            RemoteTransactionReason.UNKNOWN_CANCEL -> applyCancel(claim, attempt, clock)
            else -> error("적용 대상이 아닌 분류입니다: reason=${claim.reason}, remoteTransactionId=${claim.id}")
        }
    }

    private fun applyApproval(claim: ApplyClaim, attempt: PaymentAttempt, clock: Clock) {
        val dispatchedAt = attempt.firstDispatchedAt
        val found = if (attempt.paymentKey != null || dispatchedAt == null) {
            null
        } else {
            registry.portFor(attempt.scope).findCharge(FindChargeRequest(attempt.scope, attempt.orderId, dispatchedAt))
        }
        val listed = claim.transaction.paymentKey
        finish(claim, clock) { _, now ->
            val current = requireNotNull(attempts.findById(claim.attempt.attemptId))
            when {
                current.paymentKey != null ->
                    if (listed == null || current.paymentKey == listed) closed(ALREADY_SETTLED) else mismatch(claim)

                found is ChargeApproved -> {
                    if (listed != null && found.paymentKey != listed) return@finish mismatch(claim)
                    charges.apply(claim.attempt.attemptId, current.claimGeneration, found, now)
                    val after = requireNotNull(attempts.findById(claim.attempt.attemptId))
                    if (applied(after, found)) closed(EFFECT_APPLIED) else quarantined(APPLY_CONTRADICTION)
                }

                found is ChargeDeclined -> mismatch(claim)

                else -> retryOrExhaust(claim, now)
            }
        }
    }

    private fun applied(after: PaymentAttempt, found: ChargeApproved): Boolean = after.paymentKey == found.paymentKey &&
        when (after.status) {
            AttemptStatus.SUCCEEDED ->
                after.errorCode == null ||
                    after.errorCode == PaymentAttempt.COMPENSATION_REQUIRED

            AttemptStatus.FAILED -> refunds.findLatestByAttemptId(requireNotNull(after.id)) != null

            else -> false
        }

    private fun applyCancel(claim: ApplyClaim, attempt: PaymentAttempt, clock: Clock) {
        val approvedAt = attempt.approvedAt
        val paymentKey = attempt.paymentKey
        val found = if (approvedAt == null || paymentKey == null) {
            null
        } else {
            registry.portFor(attempt.scope)
                .findCancel(
                    FindCancelRequest(attempt.scope, attempt.orderId, approvedAt, attempt.amountKrw, paymentKey),
                )
        }
        finish(claim, clock) { root, now ->
            when (found) {
                is CancelCompleted ->
                    if (found.transactionKey != claim.transaction.remoteKey) {
                        mismatch(claim)
                    } else {
                        settleCancel(root, claim, found, now)
                    }

                is CancelRejected -> mismatch(claim)

                else -> retryOrExhaust(claim, now)
            }
        }
    }

    private fun settleCancel(
        root: Subscription,
        claim: ApplyClaim,
        found: CancelCompleted,
        now: Instant,
    ): ApplyOutcome {
        val attemptId = claim.attempt.attemptId
        val slot = refunds.findEffectSlotByAttemptId(attemptId)
        if (slot != null) {
            val refundId = requireNotNull(slot.id)
            if (slot.status == RefundStatus.SUCCEEDED && slot.remoteTransactionKey == found.transactionKey) {
                return closed(ALREADY_SETTLED)
            }
            refundResults.apply(refundId, slot.claimGeneration, found, now)
            val after = requireNotNull(refunds.findById(refundId))
            val applied =
                after.status == RefundStatus.SUCCEEDED && after.remoteTransactionKey == found.transactionKey &&
                    !after.requiresManualReview
            return if (applied) closed(EFFECT_APPLIED) else quarantined(APPLY_CONTRADICTION)
        }
        val attempt = requireNotNull(attempts.findById(attemptId))
        val cycle = requireNotNull(cycles.findByIdForUpdate(attempt.cycleId))
        val refund = refunds.save(
            Refund.reconciliation(attempt, found.transactionKey, found.canceledAt),
        )
        refundResults.settleMoney(root, cycle, refund, now)
        return closed(EFFECT_APPLIED)
    }

    private fun finish(claim: ApplyClaim, clock: Clock, decide: (Subscription, Instant) -> ApplyOutcome) {
        transactionTemplate.executeWithoutResult {
            if (!repository.lockApplying(claim.id, claim.claimGeneration)) {
                log.info(
                    "거래 대사 적용 결과 무시: remoteTransactionId={}, attempt={}, reason=claim_superseded",
                    claim.id,
                    claim.claimGeneration,
                )
                return@executeWithoutResult
            }
            val root = requireNotNull(subscriptions.findByIdForUpdate(claim.attempt.subscriptionId))
            val now = clock.instant()
            val outcome = decide(root, now)
            repository.finishApply(claim.id, outcome, now)
            val level = if (outcome.status == RemoteTransactionStatus.APPLIED) Level.INFO else Level.WARN
            log.atLevel(level).log(
                "거래 대사 적용 완료: remoteTransactionId={}, attemptId={}, reason={}, status={}, applyCode={}, attempt={}",
                claim.id,
                claim.attempt.attemptId,
                claim.reason,
                outcome.status,
                outcome.code,
                claim.claimGeneration,
            )
        }
    }

    private fun retryOrExhaust(claim: ApplyClaim, now: Instant): ApplyOutcome =
        if (claim.claimGeneration >= properties.applyLookupLimit) {
            exhausted(claim)
        } else {
            ApplyOutcome(
                RemoteTransactionStatus.PENDING_APPLY,
                nextApplyAt = now + properties.applyRetryAfter.multipliedBy(claim.claimGeneration),
            )
        }

    private fun exhausted(claim: ApplyClaim): ApplyOutcome {
        flagManualReview(claim)
        return quarantined(LOOKUP_EXHAUSTED)
    }

    private fun mismatch(claim: ApplyClaim): ApplyOutcome {
        flagManualReview(claim)
        return quarantined(LOOKUP_MISMATCH)
    }

    private fun flagManualReview(claim: ApplyClaim) {
        val attempt = requireNotNull(attempts.findByIdForUpdate(claim.attempt.attemptId))
        if (attempt.requiresManualReview) return
        attempt.flagManualReview()
        attempts.save(attempt)
    }

    private fun closed(code: RemoteApplyCode) = ApplyOutcome(RemoteTransactionStatus.APPLIED, code)

    private fun quarantined(code: RemoteApplyCode) = ApplyOutcome(RemoteTransactionStatus.QUARANTINED, code)
}

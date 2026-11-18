package com.heymoa.billing.application

import com.heymoa.billing.domain.ListGapKind
import com.heymoa.billing.domain.ListGapOutcome
import com.heymoa.billing.domain.ListGapReason
import com.heymoa.billing.domain.ListGapReason.AMOUNT_MISMATCH
import com.heymoa.billing.domain.ListGapReason.CANCELED
import com.heymoa.billing.domain.ListGapReason.KEY_MISMATCH
import com.heymoa.billing.domain.ListGapReason.LOOKUP_NOT_FOUND
import com.heymoa.billing.domain.ListGapReason.LOOKUP_REJECTED
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Refund
import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate

@Component
class CheckListGapsHandler(
    private val repository: TransactionCollectionRepository,
    private val attempts: PaymentAttemptRepository,
    private val refunds: RefundRepository,
    private val subscriptions: SubscriptionRepository,
    private val registry: BillingProviderRegistry,
    private val properties: BillingCollectionProperties,
    private val metrics: BillingMetrics,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun check(scope: ProviderScope, day: LocalDate, clock: Clock): Int {
        val notAfter = clock.instant() - properties.listLagGrace
        return repository.findListGapCandidates(scope, day, notAfter).count { candidate ->
            runCatching { checkOne(candidate, day, clock) }
                .onFailure {
                    log.warn(
                        "거래 목록 누락 확인 실패: kind={}, subjectId={}, exception={}",
                        candidate.kind,
                        candidate.id,
                        it.javaClass.simpleName,
                    )
                }
                .getOrDefault(false)
        }
    }

    private fun checkOne(candidate: ListGapCandidate, day: LocalDate, clock: Clock): Boolean {
        val verdict = when (candidate.kind) {
            ListGapKind.ATTEMPT -> lookupAttempt(candidate, requireNotNull(attempts.findById(candidate.id)))
            ListGapKind.REFUND -> lookupRefund(candidate, requireNotNull(refunds.findById(candidate.id)))
        } ?: return false
        val now = clock.instant()
        val workspaceId = transactionTemplate.execute {
            val subscriptionId = when (candidate.kind) {
                ListGapKind.ATTEMPT -> requireNotNull(attempts.findRefById(candidate.id)).subscriptionId
                ListGapKind.REFUND -> requireNotNull(refunds.findRefById(candidate.id)).subscriptionId
            }
            val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
            if (!repository.recordListGapCheck(
                    candidate,
                    day,
                    verdict.outcome,
                    verdict.reason,
                    now,
                )
            ) {
                return@execute null
            }
            if (verdict.outcome == ListGapOutcome.QUARANTINED) flagManualReview(candidate)
            root.workspaceId
        } ?: return false
        val quarantined = verdict.outcome == ListGapOutcome.QUARANTINED
        metrics.collectionGap(if (quarantined) BillingMetrics.GAP_QUARANTINED else BillingMetrics.GAP_FOUND)
        log.atLevel(if (quarantined) Level.WARN else Level.INFO).log(
            "거래 목록 누락 확인 완료: kind={}, subjectId={}, workspaceId={}, day={}, outcome={}, reason={}",
            candidate.kind,
            candidate.id,
            workspaceId,
            day,
            verdict.outcome,
            verdict.reason,
        )
        return true
    }

    private fun lookupAttempt(candidate: ListGapCandidate, attempt: PaymentAttempt): Verdict? {
        val dispatchedAt = attempt.firstDispatchedAt ?: requireNotNull(attempt.approvedAt)
        return when (
            val found = registry.portFor(
                attempt.scope,
            ).findCharge(FindChargeRequest(attempt.scope, attempt.orderId, dispatchedAt))
        ) {
            is ChargeApproved -> when {
                found.paymentKey != attempt.paymentKey -> quarantined(KEY_MISMATCH)
                found.amountKrw != attempt.amountKrw -> quarantined(AMOUNT_MISMATCH)
                found.canceled && refunds.findEffectSlotByAttemptId(candidate.id) == null -> quarantined(CANCELED)
                else -> Verdict(ListGapOutcome.FOUND, null)
            }

            is ChargeDeclined -> quarantined(LOOKUP_REJECTED)

            ChargeLookupResult.NotFound -> quarantined(LOOKUP_NOT_FOUND)

            is ChargeUnknown -> unknown(candidate, found.reason)
        }
    }

    private fun lookupRefund(candidate: ListGapCandidate, refund: Refund): Verdict? {
        val attempt = requireNotNull(attempts.findById(refund.paymentAttemptId))
        val request =
            FindCancelRequest(
                refund.scope,
                attempt.orderId,
                requireNotNull(attempt.approvedAt),
                refund.amountKrw,
                requireNotNull(attempt.paymentKey),
            )
        return when (val found = registry.portFor(refund.scope).findCancel(request)) {
            is CancelCompleted ->
                if (found.transactionKey ==
                    refund.remoteTransactionKey
                ) {
                    Verdict(ListGapOutcome.FOUND, null)
                } else {
                    quarantined(KEY_MISMATCH)
                }

            is CancelRejected -> quarantined(LOOKUP_REJECTED)

            CancelLookupResult.NotFound -> quarantined(LOOKUP_NOT_FOUND)

            is CancelUnknown -> unknown(candidate, found.reason)
        }
    }

    private fun flagManualReview(candidate: ListGapCandidate) {
        when (candidate.kind) {
            ListGapKind.ATTEMPT -> {
                val attempt = requireNotNull(attempts.findByIdForUpdate(candidate.id))
                if (!attempt.requiresManualReview) {
                    attempt.flagManualReview()
                    attempts.save(attempt)
                }
            }

            ListGapKind.REFUND -> {
                val refund = requireNotNull(refunds.findByIdForUpdate(candidate.id))
                if (!refund.requiresManualReview) {
                    refund.flagManualReview()
                    refunds.save(refund)
                }
            }
        }
    }

    private fun unknown(candidate: ListGapCandidate, reason: ProviderUnknownReason): Verdict? {
        log.warn("거래 목록 누락 확인 보류: kind={}, subjectId={}, reason={}", candidate.kind, candidate.id, reason)
        return null
    }

    private fun quarantined(reason: ListGapReason) = Verdict(ListGapOutcome.QUARANTINED, reason)

    private data class Verdict(val outcome: ListGapOutcome, val reason: ListGapReason?)
}

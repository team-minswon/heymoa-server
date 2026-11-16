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

/**
 * 거래 대사의 반대 방향(APP-1658). 목록 → 우리 기록은 분류가 보고, 이 handler 는 **우리 SUCCEEDED 승인·환불인데 PG 목록에 짝이 없는 것**을
 * 찾는다. 수집이 한 날을 끝까지 읽은 직후에만 그날을 본다 — 덜 읽은 날과 창 밖으로 밀려난 날은 「목록에 없다」를 말할 수 없다. 목록 지연에
 * 대비해 [BillingCollectionProperties.listLagGrace] 보다 최근 건은 후보가 아니다(다음 수집이 같은 날을 다시 읽을 때 본다).
 *
 * **목록은 발견용이고 확정은 단건 조회로 한다**(적용 절반과 같다). 후보마다 「PG 단건 조회(TX 밖) → 결과 TX」다.
 *
 * | 조회 | 결과 |
 * |---|---|
 * | 같은 결제 키·금액의 승인(우리 환불이 있거나 취소 표시 없음) / 같은 취소 키의 완료 | [ListGapOutcome.FOUND] — 목록 누락. 효과 없이 기록만 |
 * | 없음 / 거절 / 다른 키 / 다른 금액 / 우리 환불 없이 취소됨 | [ListGapOutcome.QUARANTINED] — 수동 확인을 세운다 |
 * | 결과 불명(PG 에 닿지 못함) | 적지 않는다. 다음 수집이 다시 본다 |
 *
 * **어떤 경우에도 우리 기록의 상태를 바꾸지 않는다** — 실패 처리·재청구·환불·권한 회수가 없고, 격리는 `requires_manual_review` 만 세운다(결제 이상
 * 감시가 세어 알린다). 확인 결과는 대상마다 한 번만 적혀([TransactionCollectionRepository.recordListGapCheck]) 같은 날을 다시 읽어도 다시 조회하거나
 * 다시 격리하지 않는다. 결과 TX 는 root → 대상 순서로 잠근다. **트랜잭션 밖에서만 부른다.**
 */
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

    /** [scope] 의 [day] 를 본다. 결과를 적은 후보 수를 돌려준다. 한 후보의 실패는 삼키고 다음 수집이 다시 본다. */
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
            // 다른 인스턴스가 먼저 적었으면 그쪽이 이미 격리했다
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

    /** null 이면 결과 불명이라 적지 않는다. */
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

                // 우리 환불(진행 중 포함)이 있으면 PG 의 취소 표시는 그 환불의 결과다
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
            FindCancelRequest(refund.scope, attempt.orderId, requireNotNull(attempt.approvedAt), refund.amountKrw)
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

    // 시도의 errorCode 는 덮지 않는다 — 까닭은 확인 기록이 갖는다. root 는 결과 TX 가 이미 잠갔다(root → 대상)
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

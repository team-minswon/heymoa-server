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

/**
 * 거래 대사의 적용 절반(APP-1561). 분류가 적용 대기([RemoteTransactionStatus.PENDING_APPLY])로 둔 두 경우만 금전 효과로 옮긴다 — 일반 복구가
 * 못 닫은 불일치를 맞추는 마지막 안전망이다.
 *
 * **목록은 발견용이고 확정은 단건 조회로 한다.** 목록 행의 금액·상태로 효과를 만들지 않는다. 행마다 「claim TX(`SKIP LOCKED`, 세대+1, 리스) →
 * PG 단건 조회(TX 밖) → 결과 TX」이고, 결과 TX 는 staging 행 → root 순서로 잠근 뒤 세대가 그대로일 때만 반영한다(리스가 지난 옛 작업자의
 * 결과는 버린다). 반영은 기존 결과 handler 가 한다 — 새 PG 호출·새 권한 지급 코드가 없다.
 *
 * - `UNKNOWN_APPROVAL`: `findCharge` 가 승인이면 [ApplyChargeResultHandler] 로 반영(지급·보상 환불은 그 규칙 그대로). 이미 다른 경로가
 *   같은 승인을 반영했으면 효과 없이 [ALREADY_SETTLED]. 조회가 거절·다른 결제 키면 [LOOKUP_MISMATCH] 격리.
 * - `UNKNOWN_CANCEL`: `findCancel` 이 그 취소 키의 완료면, 그 승인의 효과 슬롯 환불(origin 무관)이 있으면 [ApplyRefundResultHandler] 로,
 *   없으면 PG 에 취소를 보내지 않고 RECONCILIATION 환불(처음부터 SUCCEEDED)을 만들어 같은 반영([ApplyRefundResultHandler.settleMoney])을
 *   한다. root 는 지금 유료 cycle 이 그 결제일 때만 끝난다(C03 — 과거 결제의 외부 취소는 금융 사실만 고친다).
 * - 결과 불명·NotFound 는 [BillingCollectionProperties.applyLookupLimit] 번까지 다시 보고 넘으면 [LOOKUP_EXHAUSTED] 격리. 조회 횟수는 행의
 *   `claim_generation` 이다. 격리는 분류와 같이 연결한 시도에 수동 확인을 세운다.
 */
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

    /** 적용한(닫았거나 다시 볼 시각으로 돌린) 행 수. **TX 밖에서 부른다.** 한 행의 실패는 삼키고, 그 행은 리스가 지나면 다시 집힌다. */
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
        // 조회 도중 죽기를 거듭해 한도를 넘었으면 더 묻지 않는다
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
        // 이미 승인으로 아는 시도는 묻지 않는다 — 결과 TX 가 잠근 뒤 같은 결제 키인지 다시 본다
        val found = if (attempt.status == AttemptStatus.SUCCEEDED) {
            null
        } else {
            registry.portFor(
                attempt.scope,
            ).findCharge(FindChargeRequest(attempt.scope, attempt.orderId, attempt.paymentKey))
        }
        val listed = claim.transaction.paymentKey
        finish(claim, clock) { _, now ->
            val current = requireNotNull(attempts.findById(claim.attempt.attemptId))
            when {
                current.status == AttemptStatus.SUCCEEDED ->
                    if (listed == null || current.paymentKey == listed) closed(ALREADY_SETTLED) else mismatch(claim)

                found is ChargeApproved -> {
                    if (listed != null && found.paymentKey != listed) return@finish mismatch(claim)
                    charges.apply(claim.attempt.attemptId, current.claimGeneration, found, now)
                    val after = requireNotNull(attempts.findById(claim.attempt.attemptId))
                    val applied = after.status == AttemptStatus.SUCCEEDED && after.paymentKey == found.paymentKey &&
                        (after.errorCode == null || after.errorCode == PaymentAttempt.COMPENSATION_REQUIRED)
                    if (applied) closed(EFFECT_APPLIED) else quarantined(APPLY_CONTRADICTION)
                }

                found is ChargeDeclined -> mismatch(claim)

                else -> retryOrExhaust(claim, now)
            }
        }
    }

    private fun applyCancel(claim: ApplyClaim, attempt: PaymentAttempt, clock: Clock) {
        val paymentKey = attempt.paymentKey
        // 승인 사실을 아직 모르면(같은 결제의 승인 행이 아직 적용 전) 취소를 확정할 수 없다. 묻지 않고 다시 본다
        val found = if (attempt.status != AttemptStatus.SUCCEEDED || paymentKey == null) {
            null
        } else {
            registry.portFor(attempt.scope).findCancel(FindCancelRequest(attempt.scope, paymentKey, attempt.amountKrw))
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

    /** root 를 잠근 결과 TX 안. 효과 슬롯 UNIQUE 가 승인 한 건의 환불 효과를 하나로 막는다. */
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
        // 우리 환불이 없는 외부 취소. 잠금은 root → cycle → refund → grant(환불 결과 TX 와 같은 줄)
        val attempt = requireNotNull(attempts.findById(attemptId))
        val cycle = requireNotNull(cycles.findByIdForUpdate(attempt.cycleId))
        val refund = refunds.save(
            Refund.reconciliation(
                attempt,
                found.transactionKey,
                found.canceledAt,
                registry.portFor(attempt.scope).requestContractVersion,
            ),
        )
        refundResults.settleMoney(root, cycle, refund, now)
        return closed(EFFECT_APPLIED)
    }

    /** 결과 TX. staging 행 → root 를 잠그고 세대가 그대로일 때만 [decide] 를 반영한다. */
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

    // root 는 결과 TX 가 이미 잠갔다(root → 시도). 시도의 errorCode 는 덮지 않는다 — 까닭은 staging 행이 갖는다
    private fun flagManualReview(claim: ApplyClaim) {
        val attempt = requireNotNull(attempts.findByIdForUpdate(claim.attempt.attemptId))
        if (attempt.requiresManualReview) return
        attempt.flagManualReview()
        attempts.save(attempt)
    }

    private fun closed(code: RemoteApplyCode) = ApplyOutcome(RemoteTransactionStatus.APPLIED, code)

    private fun quarantined(code: RemoteApplyCode) = ApplyOutcome(RemoteTransactionStatus.QUARANTINED, code)
}

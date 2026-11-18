package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

@Component
class ChargeAttemptHandler(
    private val attempts: PaymentAttemptRepository,
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val results: ApplyChargeResultHandler,
    private val pause: ChargeSendPause,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun charge(claimed: PaymentAttempt, clock: Clock): Boolean {
        val attemptId = requireNotNull(claimed.id)
        val dispatch = when (val prepared = requireNotNull(transactionTemplate.execute { prepare(claimed, clock) })) {
            Preparation.Deferred -> return false

            Preparation.Stopped -> return true

            Preparation.NoActiveMethod -> {
                results.apply(attemptId, claimed.claimGeneration, ChargeDeclined(NO_ACTIVE_METHOD), clock.instant())
                log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attemptId, NO_ACTIVE_METHOD)
                return true
            }

            is Preparation.Dispatch -> prepared
        }
        val sent = dispatch.attempt
        val result = dispatch.port.charge(
            ChargeRequest(
                scope = sent.scope,
                billingKey = dispatch.billingKey,
                orderId = sent.orderId,
                orderName = sent.orderName,
                amountKrw = sent.amountKrw,
            ),
        )
        val lookup: ChargeLookupResult = when (result) {
            is ChargeApproved -> result.also { pause.recordSettled() }

            is ChargeDeclined -> result.also { pause.recordSettled() }

            is ChargeUnknown -> result.also { pause.recordUnknown(clock.instant()) }

            is ChargeNotSent -> {
                returnUndispatched(claimed, result, clock)
                return true
            }
        }
        results.apply(attemptId, claimed.claimGeneration, lookup, clock.instant())
        return true
    }

    private fun prepare(claimed: PaymentAttempt, clock: Clock): Preparation {
        val root = requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
        val attempt = lockClaimed(claimed) ?: return Preparation.Stopped
        val now = clock.instant()
        if (pause.isPaused(now)) {
            attempts.save(attempt.apply { deferUndispatched() })
            return Preparation.Deferred
        }
        val stopReason = when {
            root.haltedSince(attempt.chargeGenerationSnapshot) -> CHARGE_HALTED

            attempts.findAllByCycleId(attempt.cycleId).any { it.id != attempt.id && it.requiresManualReview } ->
                CYCLE_UNDER_REVIEW

            root.pastDueExpiredAt(now) -> PAST_DUE_EXPIRED

            else -> null
        }
        if (stopReason != null) {
            attempts.save(attempt.apply { fail(stopReason, now) })
            log.info("결제 승인 전송 중단 완료: attemptId={}, reason={}", attempt.id, stopReason)
            return Preparation.Stopped
        }
        val active = methods.findActiveBySubscriptionId(attempt.subscriptionId)
            ?.takeIf { it.contractId == attempt.contractId }
            ?: return Preparation.NoActiveMethod
        val bound = if (active.id == attempt.paymentMethodId) attempt else attempts.rebindUndispatched(attempt, active)
        val ciphertext = checkNotNull(active.billingKeyCiphertext) { "폐기된 수단으로 청구할 수 없습니다: methodId=${active.id}" }
        val billingKey = secrets.decrypt(ciphertext)
        val port = registry.portFor(bound.scope)
        bound.recordDispatch(now)
        return Preparation.Dispatch(attempts.save(bound), billingKey, port)
    }

    private fun returnUndispatched(claimed: PaymentAttempt, result: ChargeNotSent, clock: Clock) {
        transactionTemplate.executeWithoutResult {
            requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
            val attempt = lockClaimed(claimed) ?: return@executeWithoutResult
            attempts.save(attempt.apply { returnUndispatched(clock.instant()) })
            log.warn("결제 승인 미전송 되돌림 완료: attemptId={}, reason={}", attempt.id, result.reason)
        }
    }

    fun recover(claimed: PaymentAttempt, clock: Clock): Boolean {
        val dispatchedAt = claimed.firstDispatchedAt ?: return charge(claimed, clock)
        val port = registry.portFor(claimed.scope)
        val lookup = FindChargeRequest(claimed.scope, claimed.orderId, dispatchedAt)
        val found = port.findCharge(lookup)
        val now = clock.instant()
        val kind = cycles.findById(claimed.cycleId)?.kind
        when {
            kind == CycleKind.PURCHASE && netCancelable(claimed, found, dispatchedAt, now) ->
                netCancel(claimed, port, lookup, found, clock)

            kind == CycleKind.RENEWAL && resendable(claimed, found, dispatchedAt, now) ->
                resend(claimed, port, lookup, found, clock)

            else -> results.apply(requireNotNull(claimed.id), claimed.claimGeneration, found, now)
        }
        return true
    }

    private fun netCancelable(
        claimed: PaymentAttempt,
        found: ChargeLookupResult,
        dispatchedAt: Instant,
        now: Instant,
    ): Boolean {
        val asked = when (found) {
            ChargeLookupResult.NotFound -> true

            is ChargeApproved ->
                claimed.netCancelRequestedAt != null && !found.canceled &&
                    !found.partiallyCanceled && found.amountKrw == claimed.amountKrw

            else -> false
        }
        return asked && closing(dispatchedAt, now)
    }

    private fun closing(dispatchedAt: Instant, now: Instant): Boolean {
        val elapsed = Duration.between(dispatchedAt, now)
        return elapsed >= properties.netCancelAfter && elapsed < properties.netCancelWindow
    }

    private fun netCancel(
        claimed: PaymentAttempt,
        port: BillingProviderPort,
        lookup: FindChargeRequest,
        found: ChargeLookupResult,
        clock: Clock,
    ) {
        val attemptId = requireNotNull(claimed.id)
        if (!requestNetCancel(claimed, lookup.dispatchedAt, clock)) {
            log.info("결제 망취소 건너뜀: attemptId={}, reason={}", attemptId, ApplyChargeResultHandler.SUPERSEDED)
            return
        }
        val answer = port.netCancel(NetCancelRequest(claimed.scope, claimed.orderId))
        metrics.netCancel(netCancelOutcome(answer))
        log.info(
            "결제 망취소 응답 완료: attemptId={}, orderId={}, result={}",
            attemptId,
            claimed.orderId,
            answer.javaClass.simpleName,
        )
        val missed = found == ChargeLookupResult.NotFound
        val result = when (answer) {
            NetCancelResult.NotFound -> if (missed) ChargeDeclined(NET_CANCEL_NOT_FOUND) else undecided(found)

            NetCancelResult.Canceled, NetCancelResult.AlreadyCanceled -> {
                if (missed) {
                    log.warn(
                        "결제 망취소 승인 발견: attemptId={}, orderId={}, result={}",
                        attemptId,
                        claimed.orderId,
                        answer.javaClass.simpleName,
                    )
                }
                port.findCharge(lookup).takeIf { it is ChargeApproved && it.canceled } ?: undecided(found)
            }

            is NetCancelResult.Unknown -> undecided(found, answer.reason)
        }
        results.apply(attemptId, claimed.claimGeneration, result, clock.instant(), requireCurrentClaim = true)
    }

    private fun requestNetCancel(claimed: PaymentAttempt, dispatchedAt: Instant, clock: Clock): Boolean =
        requireNotNull(
            transactionTemplate.execute {
                val attempt = lockClaimed(claimed)
                val now = clock.instant()
                if (attempt == null || !closing(dispatchedAt, now)) {
                    false
                } else {
                    attempts.save(attempt.apply { requestNetCancel(now) })
                    true
                }
            },
        )

    private fun resendable(
        claimed: PaymentAttempt,
        found: ChargeLookupResult,
        dispatchedAt: Instant,
        now: Instant,
    ): Boolean = found == ChargeLookupResult.NotFound && claimed.resentAt == null && closing(dispatchedAt, now) &&
        sameSeoulDay(dispatchedAt, now)

    private fun resend(
        claimed: PaymentAttempt,
        port: BillingProviderPort,
        lookup: FindChargeRequest,
        found: ChargeLookupResult,
        clock: Clock,
    ) {
        val attemptId = requireNotNull(claimed.id)
        val billingKey = transactionTemplate.execute { requestResend(claimed, clock) }
        if (billingKey == null) {
            results.apply(attemptId, claimed.claimGeneration, found, clock.instant())
            return
        }
        val answer = port.charge(
            ChargeRequest(claimed.scope, billingKey, claimed.orderId, claimed.orderName, claimed.amountKrw),
        )
        metrics.chargeResend(resendOutcome(answer))
        log.info("결제 갱신 같은 주문 재전송 완료: attemptId={}, result={}", attemptId, answer.javaClass.simpleName)
        val result = when (answer) {
            is ChargeApproved -> answer

            is ChargeDeclined -> when (val again = port.findCharge(lookup)) {
                is ChargeApproved, is ChargeUnknown -> again
                is ChargeDeclined, ChargeLookupResult.NotFound -> answer
            }

            is ChargeUnknown, is ChargeNotSent -> found
        }
        results.apply(attemptId, claimed.claimGeneration, result, clock.instant())
    }

    private fun requestResend(claimed: PaymentAttempt, clock: Clock): SecretText? {
        val root = requireNotNull(subscriptions.findByIdForUpdate(claimed.subscriptionId))
        val cycle = cycles.findByIdForUpdate(claimed.cycleId)
        val attempt = lockClaimed(claimed) ?: return null
        val now = clock.instant()
        val dispatchedAt = attempt.firstDispatchedAt ?: return null
        val ciphertext = methods.findActiveBySubscriptionId(attempt.subscriptionId)
            ?.takeIf { it.id == attempt.paymentMethodId }
            ?.billingKeyCiphertext
            ?: return null
        val blocked = attempt.resentAt != null || !closing(dispatchedAt, now) || !sameSeoulDay(dispatchedAt, now) ||
            root.status !in RESENDABLE_ROOTS || cycle?.status != CycleStatus.OPEN ||
            root.haltedSince(
                attempt.chargeGenerationSnapshot,
            ) || root.cancelAtPeriodEnd || root.pastDueExpiredAt(now) ||
            attempts.findAllByCycleId(attempt.cycleId).any { it.requiresManualReview }
        if (blocked) return null
        attempts.save(attempt.apply { recordResend(now) })
        return secrets.decrypt(ciphertext)
    }

    private fun sameSeoulDay(a: Instant, b: Instant): Boolean =
        LocalDate.ofInstant(a, BillingAnchor.SEOUL) == LocalDate.ofInstant(b, BillingAnchor.SEOUL)

    private fun resendOutcome(answer: ChargeResult): String = when (answer) {
        is ChargeApproved -> BillingMetrics.APPROVED
        is ChargeDeclined -> BillingMetrics.DECLINED
        is ChargeNotSent -> BillingMetrics.NOT_SENT
        is ChargeUnknown -> BillingMetrics.UNKNOWN
    }

    private fun undecided(
        found: ChargeLookupResult,
        reason: ProviderUnknownReason = ProviderUnknownReason.UNREADABLE_RESPONSE,
    ): ChargeLookupResult = if (found == ChargeLookupResult.NotFound) found else ChargeUnknown(reason)

    private fun netCancelOutcome(answer: NetCancelResult): String = when (answer) {
        NetCancelResult.Canceled -> BillingMetrics.CANCELED
        NetCancelResult.AlreadyCanceled -> BillingMetrics.ALREADY_CANCELED
        NetCancelResult.NotFound -> BillingMetrics.NOT_FOUND
        is NetCancelResult.Unknown -> BillingMetrics.UNKNOWN
    }

    private sealed interface Preparation {
        data class Dispatch(val attempt: PaymentAttempt, val billingKey: SecretText, val port: BillingProviderPort) :
            Preparation

        data object Deferred : Preparation

        data object Stopped : Preparation

        data object NoActiveMethod : Preparation
    }

    private fun lockClaimed(claimed: PaymentAttempt): PaymentAttempt? =
        attempts.findByIdForUpdate(requireNotNull(claimed.id))
            ?.takeIf { it.claimGeneration == claimed.claimGeneration && it.status == AttemptStatus.PROCESSING }

    companion object {
        const val CHARGE_HALTED = "CHARGE_HALTED"

        const val NO_ACTIVE_METHOD = "NO_ACTIVE_METHOD"

        const val PAST_DUE_EXPIRED = "PAST_DUE_EXPIRED"

        const val CYCLE_UNDER_REVIEW = "CYCLE_UNDER_REVIEW"

        const val NET_CANCEL_NOT_FOUND = "NET_CANCEL_NOT_FOUND"

        private val RESENDABLE_ROOTS = setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
    }
}

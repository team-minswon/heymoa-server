package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.SecretText
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant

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
        val result = if (found == ChargeLookupResult.NotFound &&
            netCancelable(claimed, dispatchedAt, clock.instant())
        ) {
            netCancel(claimed, port, lookup) ?: found
        } else {
            found
        }
        results.apply(requireNotNull(claimed.id), claimed.claimGeneration, result, clock.instant())
        return true
    }

    private fun netCancelable(claimed: PaymentAttempt, dispatchedAt: Instant, now: Instant): Boolean {
        val elapsed = Duration.between(dispatchedAt, now)
        return elapsed >= properties.netCancelAfter && elapsed < properties.netCancelWindow &&
            cycles.findById(claimed.cycleId)?.kind == CycleKind.PURCHASE
    }

    private fun netCancel(
        claimed: PaymentAttempt,
        port: BillingProviderPort,
        lookup: FindChargeRequest,
    ): ChargeLookupResult? {
        val answer = port.netCancel(NetCancelRequest(claimed.scope, claimed.orderId))
        log.info(
            "결제 망취소 응답 완료: attemptId={}, orderId={}, result={}",
            claimed.id,
            claimed.orderId,
            answer.javaClass.simpleName,
        )
        return when (answer) {
            NetCancelResult.NotFound -> ChargeDeclined(NET_CANCEL_NOT_FOUND)

            NetCancelResult.Canceled, NetCancelResult.AlreadyCanceled -> {
                log.warn(
                    "결제 망취소 승인 발견: attemptId={}, orderId={}, result={}",
                    claimed.id,
                    claimed.orderId,
                    answer.javaClass.simpleName,
                )
                port.findCharge(lookup).takeIf { it is ChargeApproved && it.canceled }
            }

            is NetCancelResult.Unknown -> null
        }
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
    }
}

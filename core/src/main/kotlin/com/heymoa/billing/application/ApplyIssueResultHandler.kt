package com.heymoa.billing.application

import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Component
class ApplyIssueResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val setups: SetupRepository,
    private val contracts: ContractRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val attempts: PaymentAttemptRepository,
    private val secrets: BillingSecretPort,
    private val executeWake: BillingExecuteWakePort,
    private val access: WorkspaceAccessHandler,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(setupId: String, result: BillingKeyIssueResult, now: Instant) {
        transactionTemplate.executeWithoutResult {
            val subscriptionId = setups.findSubscriptionIdById(setupId) ?: return@executeWithoutResult
            val root = requireNotNull(subscriptions.findByIdForUpdate(subscriptionId))
            val setup = requireNotNull(setups.findByIdForUpdate(setupId))
            if (setup.status != SetupStatus.ISSUING) {
                log.info("결제 카드 발급 결과 무시: setupId={}, status={}", setupId, setup.status)
                return@executeWithoutResult
            }
            when (result) {
                is BillingKeyIssueResult.Issued -> issued(root, setup, result.billingKey, result.maskedCard, now)

                is BillingKeyIssueResult.Rejected -> {
                    setups.save(setup.apply { issueRejected(sanitizeProviderCode(result.code)) })
                    log.info("결제 카드 발급 거절 반영 완료: setupId={}, errorCode={}", setup.id, setup.failureCode)
                }

                is BillingKeyIssueResult.Unknown -> {
                    setups.save(setup.apply { issueUnknown() })
                    log.warn("결제 카드 발급 결과 불명: setupId={}, reason={}", setup.id, result.reason)
                }
            }
        }
    }

    private fun issued(
        root: Subscription,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ) {
        val contract = requireNotNull(contracts.findById(setup.contractId))
        val stale = root.haltedSince(setup.chargeGenerationSnapshot) ||
            (setup.purpose == SetupPurpose.REPLACE && root.status !in REPLACEABLE) ||
            !access.isAdmin(root.workspaceId, setup.actorUserId)
        val method = if (stale) {
            methods.save(candidateOf(contract, setup, billingKey, maskedCard, now).apply { requestKeyDeletion(now) })
        } else {
            newMethod(contract, setup, billingKey, maskedCard, now)
        }
        setups.save(setup.apply { issued(requireNotNull(method.id), now) })
        if (stale) {
            log.info(
                "결제 카드 발급 늦은 결과 삭제 예약 완료: setupId={}, methodId={}, subscriptionStatus={}",
                setup.id,
                method.id,
                root.status,
            )
            return
        }
        log.info("결제 카드 발급 반영 완료: setupId={}, methodId={}", setup.id, method.id)
        val pastDue = root.status == SubscriptionStatus.PAST_DUE
        val chargeCycleId = setup.purchaseCycleId
            ?: cycles.findOpenBySubscriptionId(setup.subscriptionId)?.id?.takeIf { pastDue }
        chargeCycleId?.let { prepareFirstCharge(root, setup, it, method, now) }
    }

    private fun newMethod(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ): PaymentMethod {
        methods.findActiveBySubscriptionId(setup.subscriptionId)?.let { old ->
            methods.save(old.apply { retire() }.apply { requestKeyDeletion(now) })
            log.info(
                "결제 빌링키 삭제 예약 완료: subscriptionId={}, count={}, reason={}",
                setup.subscriptionId,
                1,
                "replaced",
            )
        }
        return methods.save(candidateOf(contract, setup, billingKey, maskedCard, now).apply { activate() })
    }

    private fun candidateOf(
        contract: Contract,
        setup: Setup,
        billingKey: SecretText,
        maskedCard: MaskedCard?,
        now: Instant,
    ): PaymentMethod = PaymentMethod.candidate(
        contract = contract,
        payerUserId = setup.actorUserId,
        methodVersion = methods.maxMethodVersion(setup.subscriptionId) + 1,
        billingKeyCiphertext = secrets.encrypt(billingKey),
        consentVersion = setup.plan.agreementVersion,
        consentedAt = setup.createdAt ?: now,
        maskedCard = maskedCard,
    )

    private fun prepareFirstCharge(
        root: Subscription,
        setup: Setup,
        cycleId: String,
        method: PaymentMethod,
        now: Instant,
    ) {
        val cycle = requireNotNull(cycles.findByIdForUpdate(cycleId))
        val tried = attempts.findAllByCycleId(cycleId)
        val skip = when {
            root.chargeGeneration != setup.chargeGenerationSnapshot || !root.acceptNewGrants -> "charges_halted"
            cycle.status != CycleStatus.OPEN -> "cycle_closed"
            tried.any { it.status.holdsEffectSlot } -> "slot_taken"
            else -> null
        }
        if (skip != null) {
            log.info("결제 첫 승인 건너뜀: setupId={}, cycleId={}, reason={}", setup.id, cycleId, skip)
            return
        }
        val attempt = attempts.save(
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
        log.info(
            "결제 첫 승인 예약 완료: setupId={}, cycleId={}, attemptId={}, kind={}",
            setup.id,
            cycleId,
            attempt.id,
            cycle.kind,
        )
        if (root.autoRetryAt != null) subscriptions.save(root.apply { clearAutoRetry() })
        afterCommit(executeWake::wake)
    }

    private companion object {
        val REPLACEABLE = setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
    }
}

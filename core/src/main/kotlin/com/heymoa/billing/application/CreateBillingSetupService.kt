package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class CreateBillingSetupService(
    private val commandHandler: BillingCommandHandler,
    private val contracts: ContractRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val registry: BillingProviderRegistry,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateBillingSetupCommand): BillingSetupCreated {
        val workspace = commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        if (command.purpose == SetupPurpose.PURCHASE) commandHandler.requireEnforced(command.workspaceId)
        val root = commandHandler.lockOrOpenRoot(workspace)
        val subscriptionId = requireNotNull(root.id)
        val now = clock.instant()
        val fingerprint = BillingCommandHandler.fingerprint(
            command.purpose,
            command.expectedProductVersion,
            command.agreementVersion,
        )
        commandHandler.replay(command.userId, subscriptionId, OPERATION, command.requestKey, fingerprint)?.let {
            return createdOf(requireNotNull(setups.findById(it)), created = false)
        }

        val inProgress = setups.findInProgressBySubscriptionId(subscriptionId)?.let { current ->
            if (current.status.closableBeforeStart && current.expiresAt <= now) {
                setups.save(current.apply { expire() })
                null
            } else {
                current
            }
        }
        if (inProgress != null) {
            if (inProgress.actorUserId != command.userId) throw BillingInProgressException()
            record(command, subscriptionId, fingerprint, requireNotNull(inProgress.id))
            return createdOf(inProgress, created = false)
        }
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) throw BillingInProgressException()
        if (command.purpose == SetupPurpose.PURCHASE && !purchasable(root, now)) throw BillingStateChangedException()
        if (command.purpose == SetupPurpose.REPLACE &&
            root.status != SubscriptionStatus.ACTIVE && root.status != SubscriptionStatus.PAST_DUE
        ) {
            throw BillingStateChangedException()
        }
        if (command.expectedProductVersion != properties.plan.policyVersion ||
            command.agreementVersion != properties.agreementVersion
        ) {
            throw BillingStateChangedException()
        }

        val contract = commandHandler.contractOf(root, newPurchase = command.purpose == SetupPurpose.PURCHASE)
        val port = registry.portFor(contract.scope)
        val setup = setups.save(
            Setup.create(
                contract = contract,
                actorUserId = command.userId,
                purpose = command.purpose,
                expiresAt = now + properties.setupTtl,
                chargeGeneration = root.chargeGeneration,
                plan = planSnapshotOf(properties, port.testPaymentNotice(contract.scope)),
            ),
        )
        val setupId = requireNotNull(setup.id)
        record(command, subscriptionId, fingerprint, setupId)
        log.info(
            "결제 카드 등록 시작 완료: workspaceId={}, userId={}, setupId={}, purpose={}",
            command.workspaceId,
            command.userId,
            setupId,
            command.purpose,
        )
        return createdOf(setup, created = true)
    }

    private fun purchasable(root: Subscription, now: Instant): Boolean =
        (root.status == SubscriptionStatus.FREE || root.status == SubscriptionStatus.ENDED) &&
            grants.findEffective(requireNotNull(root.id), now).none { it.sourceKind == GrantSourceKind.PAID }

    private fun record(
        command: CreateBillingSetupCommand,
        subscriptionId: String,
        fingerprint: ByteArray,
        setupId: String,
    ) = commandHandler.record(
        command.userId,
        subscriptionId,
        OPERATION,
        command.requestKey,
        fingerprint,
        setupId,
    )

    private fun createdOf(setup: Setup, created: Boolean): BillingSetupCreated {
        val contract = requireNotNull(contracts.findById(setup.contractId))
        return BillingSetupCreated(
            setupId = requireNotNull(setup.id),
            purpose = setup.purpose,
            status = setup.status,
            planCode = setup.plan.planCode,
            amountKrw = setup.plan.amountKrw,
            currency = setup.plan.currency,
            recordingAllowanceMinutes = setup.plan.recordingAllowanceMinutes,
            agreementVersion = setup.plan.agreementVersion,
            provider = contract.scope.provider,
            testPaymentNotice = setup.plan.testPaymentNotice,
            expiresAt = setup.expiresAt,
            created = created,
        )
    }

    companion object {
        private val OPERATION = BillingOperation.CREATE_SETUP
    }
}

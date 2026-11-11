package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * 카드 등록을 연다(구매 PURCHASE·수단 교체 REPLACE). 금액·상품·동의 조건·안내 유형·customerKey·state digest·만료를 setup 에 굳힌다.
 * state 원문은 응답의 등록 파라미터로 **한 번만** 나가고 저장하지 않는다 — 같은 requestKey 재전송이나 본인 진행 중 등록을 돌려줄 때는
 * 등록 파라미터가 없다(그 등록은 취소하고 새로 열어야 한다).
 */
@Service
class CreateBillingSetupService(
    private val commandHandler: BillingCommandHandler,
    private val contracts: ContractRepository,
    private val setups: SetupRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val registry: BillingProviderRegistry,
    private val secrets: BillingSecretPort,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val random = SecureRandom()

    @Transactional
    operator fun invoke(command: CreateBillingSetupCommand): BillingSetupCreated {
        val workspace = commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockOrOpenRoot(workspace)
        val subscriptionId = requireNotNull(root.id)
        val now = clock.instant()
        val fingerprint = BillingCommandHandler.fingerprint(
            command.purpose,
            command.expectedProductVersion,
            command.agreementVersion,
        )
        commandHandler.replay(command.userId, subscriptionId, OPERATION, command.requestKey, fingerprint)?.let {
            return createdOf(requireNotNull(setups.findById(it)), registration = null)
        }

        val inProgress = setups.findInProgressBySubscriptionId(subscriptionId)?.let { current ->
            if (current.status.closableBeforeStart && current.expiresAt <= now) {
                // sweep 전에 만료된 시작 전 등록은 이 TX 에서 닫아 슬롯을 비운다
                setups.save(current.apply { expire() })
                null
            } else {
                current
            }
        }
        if (inProgress != null) {
            if (inProgress.actorUserId != command.userId) throw BillingInProgressException()
            record(command, subscriptionId, fingerprint, requireNotNull(inProgress.id), now)
            return createdOf(inProgress, registration = null)
        }
        if (attempts.existsUnsettledBySubscriptionId(subscriptionId)) throw BillingInProgressException()
        if (command.purpose == SetupPurpose.PURCHASE && !purchasable(root, now)) throw BillingStateChangedException()
        if (command.expectedProductVersion != properties.plan.policyVersion ||
            command.agreementVersion != properties.agreementVersion
        ) {
            throw BillingStateChangedException()
        }

        val contract = requireNotNull(contracts.findById(requireNotNull(root.activeContractId)))
        val port = registry.portFor(contract.scope)
        val state = newState()
        val setup = setups.save(
            Setup.create(
                contract = contract,
                actorUserId = command.userId,
                purpose = command.purpose,
                stateDigest = secrets.digest(state),
                providerCustomerKey = UUID.randomUUID().toString(),
                expiresAt = now + properties.setupTtl,
                chargeGeneration = root.chargeGeneration,
                requestContractVersion = port.requestContractVersion,
                plan = planOf(contract),
            ),
        )
        val setupId = requireNotNull(setup.id)
        val registration = port.startRegistration(
            StartRegistrationRequest(contract.scope, setupId, setup.providerCustomerKey, SecretText(state)),
        )
        record(command, subscriptionId, fingerprint, setupId, now)
        log.info(
            "결제 카드 등록 시작 완료: workspaceId={}, userId={}, setupId={}, purpose={}",
            command.workspaceId,
            command.userId,
            setupId,
            command.purpose,
        )
        return createdOf(setup, registration)
    }

    /** 첫 구매·재구매는 유효한 유료 지급이 없고 FREE·ENDED 일 때만이다. 문자열 ACTIVE 가 아니라 지급으로 본다. */
    private fun purchasable(root: Subscription, now: Instant): Boolean =
        (root.status == SubscriptionStatus.FREE || root.status == SubscriptionStatus.ENDED) &&
            grants.findEffective(requireNotNull(root.id), now).none { it.sourceKind == GrantSourceKind.PAID }

    private fun planOf(contract: Contract) = PlanSnapshot(
        planCode = properties.plan.code,
        policyVersion = properties.plan.policyVersion,
        amountKrw = properties.plan.amountKrw,
        currency = PlanSnapshot.KRW,
        recordingAllowanceMinutes = properties.plan.recordingAllowanceMinutes,
        agreementVersion = properties.agreementVersion,
        testPaymentNotice = contract.scope.testPaymentNotice,
    )

    private fun record(
        command: CreateBillingSetupCommand,
        subscriptionId: String,
        fingerprint: ByteArray,
        setupId: String,
        now: Instant,
    ) = commandHandler.record(
        command.userId,
        subscriptionId,
        OPERATION,
        command.requestKey,
        fingerprint,
        RESULT_KIND,
        setupId,
        now,
    )

    private fun newState(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(STATE_BYTES).also(random::nextBytes))

    private fun createdOf(setup: Setup, registration: RegistrationStart?): BillingSetupCreated {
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
            registration = registration,
        )
    }

    companion object {
        private val OPERATION = BillingOperation.CREATE_SETUP
        private const val RESULT_KIND = "SETUP"

        /** 256비트. 원문은 브라우저 callback 에만 실린다. */
        private const val STATE_BYTES = 32
    }
}

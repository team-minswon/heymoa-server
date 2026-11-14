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

/**
 * 카드 등록을 연다(구매 PURCHASE·수단 교체 REPLACE). 금액·상품·동의 조건·안내 유형·만료를 setup 에 굳힌다. PG 를 부르지
 * 않는다 — 카드는 다음 요청(`SubmitBillingCardService`)이 제출한다. 같은 requestKey 재전송이나 본인 진행 중 등록은 그 등록을 돌려준다.
 */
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
        // 집행 목록은 새 구매만 막는다. 카드 변경(REPLACE)은 목록에서 뺀 유료 공간도 받는다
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
                // sweep 전에 만료된 시작 전 등록은 이 TX 에서 닫아 슬롯을 비운다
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
        // 카드 교체는 지금 유료(ACTIVE) 구독의 수단만 바꾼다. 청구·갱신 재개는 하지 않는다. 미납 유예(PAST_DUE) 중이면 새 카드로 열린 갱신을
        // 바로 다시 청구한다(APP-1623, 발급 결과 TX). 등록한 ADMIN 이 새 결제자다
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

    /** 첫 구매·재구매는 유효한 유료 지급이 없고 FREE·ENDED 일 때만이다. 문자열 ACTIVE 가 아니라 지급으로 본다. */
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

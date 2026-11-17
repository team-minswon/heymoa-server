package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.SubmitBillingCardCommand
import com.heymoa.billing.application.exception.BillingCardRateLimitedException
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Service
class SubmitBillingCardService(
    private val commandHandler: BillingCommandHandler,
    private val subscriptions: SubscriptionRepository,
    private val setups: SetupRepository,
    private val contracts: ContractRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val registry: BillingProviderRegistry,
    private val results: ApplyIssueResultHandler,
    private val rateLimit: BillingCardRateLimitPort,
    private val view: BillingSetupViewHandler,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: SubmitBillingCardCommand): BillingSetupStatusResult {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "카드 제출은 트랜잭션 밖에서 불러야 합니다" }
        val scope = transactionTemplate.execute { claim(command) }
        if (scope != null) {
            val result = registry.portFor(
                scope,
            ).issueBillingKey(IssueBillingKeyRequest(scope, command.setupId, command.card))
            results.apply(command.setupId, result, clock.instant())
        }
        return requireNotNull(
            transactionTemplate.execute {
                view.statusOf(requireNotNull(setups.findById(command.setupId)), command.workspaceId, accessLost = false)
            },
        )
    }

    private fun claim(command: SubmitBillingCardCommand): ProviderScope? {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingSetupNotFoundException()
        val setup = setups.findByIdForUpdate(command.setupId)
            ?.takeIf { it.subscriptionId == root.id && it.actorUserId == command.userId }
            ?: throw BillingSetupNotFoundException()
        if (setup.status != SetupStatus.CREATED) return null
        val now = clock.instant()
        if (setup.expiresAt <= now) {
            setups.save(setup.apply { expire() })
            return null
        }
        if (attempts.existsUnsettledBySubscriptionId(setup.subscriptionId)) {
            rejected(setup, root.workspaceId, "in_progress")
            throw BillingInProgressException()
        }
        val cycleId = if (setup.purpose == SetupPurpose.PURCHASE) purchaseCycleId(root, setup) else null
        rateLimit.tryAcquire(command.userId, command.workspaceId, properties.cardAttempt)?.let { scope ->
            log.info(
                "카드 제출 거절: reason=rate_limited, scope={}, workspaceId={}, userId={}, setupId={}",
                scope,
                command.workspaceId,
                command.userId,
                command.setupId,
            )
            rejected(setup, root.workspaceId, "rate_limited")
            throw BillingCardRateLimitedException()
        }
        setups.save(setup.apply { startIssue(cycleId, now + properties.lease) })
        log.info(
            "결제 카드 발급 요청 접수 완료: workspaceId={}, userId={}, setupId={}, cycleId={}",
            command.workspaceId,
            command.userId,
            command.setupId,
            cycleId,
        )
        productEvents.record(
            ProductEvent(
                ProductEventName.BILLING_CARD_SUBMITTED,
                command.userId,
                command.workspaceId,
                mapOf("purpose" to setup.purpose.name.lowercase()),
            ),
        )
        return requireNotNull(contracts.findById(setup.contractId)).scope
    }

    private fun purchaseCycleId(root: Subscription, setup: Setup): String? {
        val open = cycles.findOpenBySubscriptionIdForUpdate(setup.subscriptionId)
        if (open != null) {
            if (open.contractId == setup.contractId && open.planSnapshot == setup.plan) return open.id
            val tried = attempts.findAllByCycleId(requireNotNull(open.id))
            if (tried.any { it.status != AttemptStatus.FAILED || it.requiresManualReview }) {
                rejected(setup, root.workspaceId, "state_changed")
                throw BillingStateChangedException()
            }
            cycles.save(open.apply { abandon() })
            log.info("결제 cycle 조건 변경으로 종료 완료: cycleId={}, setupId={}", open.id, setup.id)
        }
        val created = cycles.save(
            Cycle.purchase(setup.subscriptionId, setup.contractId, root.allocateCycleNumber(), setup.plan),
        )
        subscriptions.save(root)
        return created.id
    }

    private fun rejected(setup: Setup, workspaceId: String, reason: String) = productEvents.recordEvenIfRolledBack(
        ProductEvent(
            ProductEventName.BILLING_CARD_REJECTED,
            setup.actorUserId,
            workspaceId,
            mapOf("purpose" to setup.purpose.name.lowercase(), "reason" to reason),
        ),
    )
}

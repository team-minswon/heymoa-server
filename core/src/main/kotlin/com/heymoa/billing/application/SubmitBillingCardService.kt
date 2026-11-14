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

/**
 * 열린 등록에 카드를 제출해 빌키를 발급받는다(APP-1600). 그 공간의 ADMIN 이고 그 등록을 연 사람만 부른다. 요청 스레드에서 세 토막이다.
 *
 * 1. 선점 TX(workspace → root → setup → cycle): CREATED 만 ISSUING 으로 옮긴다 — 같은 등록의 동시 제출·중복 클릭은 하나만 통과하고 나머지는
 *    지금 상태를 돌려받는다. 구매면 같은 조건의 OPEN cycle 을 재사용하거나 만들어 잇는다. 미정산 거래가 있으면 409, 만료됐으면 EXPIRED 로
 *    닫고 보내지 않는다. 모든 판정을 지난 뒤 마지막으로 제출 시도 상한([BillingProperties.CardAttempt])을 센다 — 넘으면 429 이고 이 TX 를
 *    되돌려 등록은 CREATED 그대로, PG 는 부르지 않는다. 등록을 연 뒤 청구가 멈췄으면 청구 중단 리스너가 이미 CANCELED 로 닫았다([HaltBillingOnResponsibleLeft]).
 * 2. **TX 밖에서** [BillingProviderPort.issueBillingKey] 를 한 번 부른다. 카드 정보는 이 호출이 끝나면 버린다(어디에도 저장하지 않는다).
 * 3. 결과 TX([ApplyIssueResultHandler]): 발급됨·거절·결과 불명. 결과 불명은 다시 보내지 않고 닫는다.
 *
 * 첫 승인은 결과 TX 가 PENDING 으로 만들고 보내는 것은 실행 tick 이다 — 결과 TX 가 커밋된 뒤 그 tick 을 한 번 깨운다([BillingExecuteWakePort]).
 * 선점한 요청이 결과를 반영하지 못하고 죽으면 리스가 지난 뒤 복구 tick 이 ISSUE_UNKNOWN 으로 닫는다([ExpireBillingSetupsHandler]).
 */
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

    /** 이 요청이 발급을 맡았으면 보낼 scope 를, 아니면 null 을 돌려준다(지금 상태를 그대로 보인다). */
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

    /**
     * 같은 계약·같은 상품·동의 조건의 OPEN cycle 은 재사용한다. 계약이나 조건이 다르면 그 금액을 이 동의로 청구하지 않는다 — 확정 실패만 있고
     * 미정산·수동 확인·승인이 없을 때만 ABANDONED 로 닫고 새 cycle 을 연다(설계 19). 그 밖은 상태가 바뀐 것으로 거절한다.
     */
    private fun purchaseCycleId(root: Subscription, setup: Setup): String? {
        val open = cycles.findOpenBySubscriptionIdForUpdate(setup.subscriptionId)
        if (open != null) {
            // 계약이 바뀌었으면(새 구매에서 새 계약이 붙음, D04 8번) 조건이 바뀐 것과 같이 다룬다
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

    /** PG 에 보내기 전의 거절. 곧 던질 예외가 선점 TX 를 되돌리므로 롤백돼도 남기는 길로 센다. 사람은 등록을 연 ADMIN(= 제출자) */
    private fun rejected(setup: Setup, workspaceId: String, reason: String) = productEvents.recordEvenIfRolledBack(
        ProductEvent(
            ProductEventName.BILLING_CARD_REJECTED,
            setup.actorUserId,
            workspaceId,
            mapOf("purpose" to setup.purpose.name.lowercase(), "reason" to reason),
        ),
    )
}

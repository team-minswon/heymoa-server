package com.heymoa.support.fixture

import com.heymoa.billing.application.ContractRepository
import com.heymoa.billing.application.CycleRepository
import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.PaymentMethodRepository
import com.heymoa.billing.application.SetupRepository
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * 결제 표 저장 fixture(PRO-75). [Fixtures] 와 같은 조각·조합 규약이다. billing 표는 workspace·user FK 가 없어 공간·사용자 행을
 * 만들지 않고 임의의 13자 id 를 쓴다 — 대상 코드가 그 행을 읽지 않는다(논리 참조).
 */
@Component
class BillingFixtures(
    private val subscriptions: SubscriptionRepository,
    private val contracts: ContractRepository,
    private val cycles: CycleRepository,
    private val methods: PaymentMethodRepository,
    private val attempts: PaymentAttemptRepository,
    private val setups: SetupRepository,
) {
    // ── 조합 ──────────────────────────────────────────────

    /** root INSERT → contract INSERT → root 의 계약 포인터 UPDATE. 행 3번. */
    fun root(workspaceId: String = id13(), scope: ProviderScope = FAKE_SCOPE): BillingRoot {
        val saved = subscriptions.save(Subscription.open(workspaceId, "제품팀"))
        val contract = contracts.save(Contract.connect(requireNotNull(saved.id), scope))
        val subscription = subscriptions.save(saved.apply { connectContract(requireNotNull(contract.id)) })
        return BillingRoot(subscription, contract)
    }

    // ── 조각 ──────────────────────────────────────────────

    /** OPEN 구매 cycle 하나. root 의 cycle 번호를 집어 함께 저장한다. */
    fun cycle(root: BillingRoot, contract: Contract = root.contract): Cycle {
        val subscription = requireNotNull(subscriptions.findById(root.subscriptionId))
        val number = subscription.allocateCycleNumber()
        subscriptions.save(subscription)
        return cycles.save(Cycle.purchase(root.subscriptionId, requireNotNull(contract.id), number, PLAN))
    }

    /** ACTIVE 수단 하나. 지문은 매번 다르다. */
    fun method(root: BillingRoot, contract: Contract = root.contract, activate: Boolean = true): PaymentMethod {
        val version = methods.maxMethodVersion(root.subscriptionId) + 1
        val method = PaymentMethod.candidate(
            contract, id13(), version, "customer-$version", byteArrayOf(1, 2, 3),
            UUID.randomUUID().toString().toByteArray(), "test-v1", PLAN.agreementVersion, Instant.now(), null,
        )
        return methods.save(method.apply { if (activate) activate() })
    }

    fun attempt(
        cycle: Cycle,
        method: PaymentMethod,
        attemptNumber: Int = 1,
        runAt: Instant = Instant.now(),
    ): PaymentAttempt = attempts.save(
        PaymentAttempt.prepare(
            cycle,
            method,
            attemptNumber,
            "order-${id13()}",
            "월 구독",
            0,
            runAt,
        ),
    )

    fun setup(root: BillingRoot, expiresAt: Instant = Instant.now().plusSeconds(1800)): Setup = setups.save(
        Setup.create(
            root.contract,
            id13(),
            SetupPurpose.PURCHASE,
            UUID.randomUUID().toString().toByteArray(),
            "customer",
            expiresAt,
            0,
            PLAN,
        ),
    )

    companion object {
        val FAKE_SCOPE = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "heymoa-fake")

        /** 상품 조건은 설정 기본값을 그대로 잇는다 — 가격을 바꾸면 시험이 따라온다. */
        val PLAN =
            PlanSnapshot(
                "PRO",
                "TEST_MONTHLY_V1",
                BillingProperties.Plan().amountKrw,
                "KRW",
                null,
                "BILLING_TEST_V1",
                null,
            )

        fun id13(): String = UUID.randomUUID().toString().replace("-", "").take(13)
    }
}

data class BillingRoot(val subscription: Subscription, val contract: Contract) {
    val subscriptionId: String get() = requireNotNull(subscription.id)
    val contractId: String get() = requireNotNull(contract.id)
}

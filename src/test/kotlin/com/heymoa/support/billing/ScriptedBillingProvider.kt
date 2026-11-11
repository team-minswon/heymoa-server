package com.heymoa.support.billing

import com.heymoa.billing.application.BillingProviderPort
import com.heymoa.billing.application.CancelLookupResult
import com.heymoa.billing.application.CancelRequest
import com.heymoa.billing.application.CancelResult
import com.heymoa.billing.application.ChargeApproved
import com.heymoa.billing.application.ChargeDeclined
import com.heymoa.billing.application.ChargeLookupResult
import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.application.ChargeResult
import com.heymoa.billing.application.ChargeUnknown
import com.heymoa.billing.application.FindCancelRequest
import com.heymoa.billing.application.FindChargeRequest
import com.heymoa.billing.application.IssueBillingKeyRequest
import com.heymoa.billing.application.IssueBillingKeyResult
import com.heymoa.billing.application.MutationRetryPolicy
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.RegistrationStart
import com.heymoa.billing.application.StartRegistrationRequest
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 시험용 FAKE PG. 메모리 장부가 **요청 수**와 **승인 효과 수**를 따로 센다 — 응답을 잃은 요청을 같은 키로 다시 보내도 효과는 하나여야 한다.
 * 결과는 주문별 스크립트다: 주문이 처음 올 때 [nextCharge] 대기열의 앞을 꺼내 그 주문에 묶는다(비면 승인). 같은 주문의 재전송·조회는
 * 묶인 결과를 따른다. 실제 PG 의 재시도 계약을 증명하지 않는다.
 *
 * 공유 컨텍스트에 한 벌만 올린다([AbstractIntegrationTest] 의 `@Import`). 쓰는 시험은 `@BeforeEach` 에서 [reset] 한다.
 */
class ScriptedBillingProvider : BillingProviderPort {
    enum class Charge {
        APPROVE,
        DECLINE,

        /** 효과는 남기고 첫 응답만 잃는다(Unknown). 재전송·조회는 승인을 본다. */
        LOSE_RESPONSE,

        /** 효과 없이 늘 Unknown. 조회는 NotFound. */
        UNKNOWN_NO_EFFECT,

        /** 효과를 남긴 뒤 [release] 까지 응답을 붙든다. */
        HOLD,
    }

    enum class Issue {
        ISSUE,
        REJECT,
        UNKNOWN,
    }

    override val provider = BillingProvider.FAKE

    @Volatile
    var retryWindow: Duration? = Duration.ofDays(14)

    val issueRequests = AtomicInteger()
    val chargeRequests = AtomicInteger()
    val findRequests = AtomicInteger()

    /** 주문별 승인 효과. 크기가 실제 승인 수다. */
    val approvals = ConcurrentHashMap<String, ChargeApproved>()

    private val nextCharges = ConcurrentLinkedQueue<Charge>()
    private val nextIssues = ConcurrentLinkedQueue<Issue>()
    private val chargeByOrder = ConcurrentHashMap<String, Charge>()
    private val callsByOrder = ConcurrentHashMap<String, AtomicInteger>()
    private val billingKeysByIdempotencyKey = ConcurrentHashMap<String, String>()

    @Volatile
    private var held = CountDownLatch(1)

    @Volatile
    private var released = CountDownLatch(1)

    fun nextCharge(vararg scripts: Charge) = nextCharges.addAll(scripts)

    fun nextIssue(vararg scripts: Issue) = nextIssues.addAll(scripts)

    /** HOLD 주문이 효과를 남기고 붙들릴 때까지 기다린다. */
    fun awaitHeld() = check(held.await(10, TimeUnit.SECONDS)) { "HOLD 주문이 오지 않았습니다" }

    fun release() = released.countDown()

    fun reset() {
        retryWindow = Duration.ofDays(14)
        issueRequests.set(0)
        chargeRequests.set(0)
        findRequests.set(0)
        approvals.clear()
        nextCharges.clear()
        nextIssues.clear()
        chargeByOrder.clear()
        callsByOrder.clear()
        billingKeysByIdempotencyKey.clear()
        released.countDown()
        held = CountDownLatch(1)
        released = CountDownLatch(1)
    }

    override fun retryPolicy(scope: ProviderScope) = MutationRetryPolicy(retryWindow)

    override fun startRegistration(request: StartRegistrationRequest) = RegistrationStart(
        redirectUrl = "https://fake-pg.test/authorize?setupId=${request.setupId}&state=${request.state.reveal()}",
        parameters = mapOf("customerKey" to request.customerKey.orEmpty()),
    )

    override fun issueBillingKey(request: IssueBillingKeyRequest): IssueBillingKeyResult {
        issueRequests.incrementAndGet()
        return when (nextIssues.poll() ?: Issue.ISSUE) {
            Issue.ISSUE -> {
                val key = billingKeysByIdempotencyKey.computeIfAbsent(
                    request.idempotencyKey ?: UUID.randomUUID().toString(),
                ) {
                    "bk-" + UUID.randomUUID()
                }
                IssueBillingKeyResult.Issued(
                    SecretText(key),
                    request.customerKey,
                    MaskedCard("시험카드", "4330****1234", "CREDIT"),
                )
            }

            Issue.REJECT -> IssueBillingKeyResult.Rejected("INVALID_CARD")

            Issue.UNKNOWN -> IssueBillingKeyResult.Unknown(ProviderUnknownReason.TIMEOUT)
        }
    }

    override fun charge(request: ChargeRequest): ChargeResult {
        chargeRequests.incrementAndGet()
        val script = chargeByOrder.computeIfAbsent(request.orderId) { nextCharges.poll() ?: Charge.APPROVE }
        val call = callsByOrder.computeIfAbsent(request.orderId) { AtomicInteger() }.incrementAndGet()
        return when (script) {
            Charge.APPROVE -> effect(request)

            Charge.DECLINE -> ChargeDeclined("REJECT_CARD_PAYMENT")

            Charge.LOSE_RESPONSE -> effect(request).let {
                if (call ==
                    1
                ) {
                    ChargeUnknown(ProviderUnknownReason.CONNECTION)
                } else {
                    it
                }
            }

            Charge.UNKNOWN_NO_EFFECT -> ChargeUnknown(ProviderUnknownReason.TIMEOUT)

            Charge.HOLD -> effect(request).also {
                held.countDown()
                check(released.await(30, TimeUnit.SECONDS)) { "HOLD 주문이 풀리지 않았습니다" }
            }
        }
    }

    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        findRequests.incrementAndGet()
        approvals[request.orderId]?.let { return it }
        return if (chargeByOrder[request.orderId] == Charge.DECLINE) {
            ChargeDeclined("REJECT_CARD_PAYMENT")
        } else {
            ChargeLookupResult.NotFound
        }
    }

    override fun cancel(request: CancelRequest): CancelResult = throw UnsupportedOperationException("환불은 다음 묶음입니다")

    override fun findCancel(request: FindCancelRequest): CancelLookupResult =
        throw UnsupportedOperationException("환불은 다음 묶음입니다")

    private fun effect(request: ChargeRequest): ChargeApproved = approvals.computeIfAbsent(request.orderId) {
        ChargeApproved("pay-${request.orderId}", Instant.now(), request.amountKrw)
    }
}

/** 시험이 집행 대상 공간을 더한다. 운영 기본값처럼 비어 시작한다. */
class EnforcedBillingWorkspaces {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun enforce(workspaceId: String) {
        ids += workspaceId
    }
}

@TestConfiguration
class BillingTestConfig {
    @Bean
    fun scriptedBillingProvider(): ScriptedBillingProvider = ScriptedBillingProvider()

    @Bean
    fun enforcedBillingWorkspaces(): EnforcedBillingWorkspaces = EnforcedBillingWorkspaces()

    /**
     * 집행 목록만 시험이 바꿀 수 있는 집합으로 갈아 끼운다. `@DynamicPropertySource` 없이 공간 id(TSID)를 넣으려는 것이고 나머지는
     * 설정 기본값이다(시험 yml 의 `billing.*` 는 fake 어댑터 스위치뿐이라 잃는 값이 없다).
     */
    @Bean
    @Primary
    fun testBillingProperties(enforced: EnforcedBillingWorkspaces) =
        com.heymoa.shared.infra.BillingProperties(enforcedWorkspaceIds = enforced.ids)
}

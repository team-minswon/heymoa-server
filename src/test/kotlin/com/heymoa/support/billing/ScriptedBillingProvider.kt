package com.heymoa.support.billing

import com.heymoa.billing.application.BillingKeyIssueResult
import com.heymoa.billing.application.BillingProviderPort
import com.heymoa.billing.application.CancelCompleted
import com.heymoa.billing.application.CancelLookupResult
import com.heymoa.billing.application.CancelRejected
import com.heymoa.billing.application.CancelRequest
import com.heymoa.billing.application.CancelResult
import com.heymoa.billing.application.CancelUnknown
import com.heymoa.billing.application.ChargeApproved
import com.heymoa.billing.application.ChargeDeclined
import com.heymoa.billing.application.ChargeLookupResult
import com.heymoa.billing.application.ChargeNotSent
import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.application.ChargeResult
import com.heymoa.billing.application.ChargeUnknown
import com.heymoa.billing.application.DeleteBillingKeyRequest
import com.heymoa.billing.application.DeleteBillingKeyResult
import com.heymoa.billing.application.FindCancelRequest
import com.heymoa.billing.application.FindChargeRequest
import com.heymoa.billing.application.IssueBillingKeyRequest
import com.heymoa.billing.application.NetCancelRequest
import com.heymoa.billing.application.NetCancelResult
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 시험용 FAKE PG(어댑터 자리). 나이스페이 모양이다(APP-1600): 멱등키가 없고, **PG 에 닿은 같은 주문번호의 두 번째 승인은 원 결과를 돌려주지
 * 않고 불명**이다. 카드 등록은 카드 정보로 빌키를 발급받는 것이고 발급마다 새 키다([issuedKeys]). 대역은 카드 정보를 담아 두지 않는다 —
 * 보낸 요청은 주문번호(등록 id)만 [sentIssues] 에 남긴다.
 * 메모리 장부가 **요청 수**와 **승인·취소 효과 수**를 따로 센다. 효과는 (orderId, 금액) 으로 묶는다. 보낸 요청은 [sentCharges]·[sentFinds]·
 * [sentCancels] 에 그대로 남는다.
 * 결과는 주문별 스크립트다: 주문이 처음 올 때 [nextCharge] 대기열의 앞을 꺼내 그 주문에 묶는다(비면 승인). 조회는 묶인 결과를 따른다.
 * 「승인은 있지만 조회에 아직 안 보인다」는 장부를 지우지 않고 [lookupVisible] 로 만든다. 취소된 승인은 조회에 늘 보이고 취소 표시가 붙는다
 * (나이스페이 `cancelled`). 취소는 어댑터 계약대로 「이미 취소」를 조회로 확정한다(보이면 완료, 아니면 불명). 망취소는 장부대로 답한다 —
 * 승인이 있으면 취소 효과를 남기고 취소, 이미 취소면 이미 취소, 없으면 없음이다. [netCancelAnswer] 는 효과는 장부대로 두고 답만 바꾼다.
 * 실제 PG 의 계약을 증명하지 않는다.
 *
 * 빌키 발급·승인·조회는 **트랜잭션 밖에서만** 불려야 한다. 안에서 불리면 예외를 던지고 [verifyNoCallInTransaction] 이 실패한다 — tick 이
 * 실패를 삼켜 로그로만 남기므로 예외만으로는 시험이 빨개지지 않는다.
 *
 * 공유 컨텍스트에 한 벌만 올린다([AbstractIntegrationTest] 의 `@Import`). 쓰는 시험은 `@BeforeEach` 에서 [reset] 하고 `@AfterEach` 에서
 * [verifyNoCallInTransaction] 한다.
 */
class ScriptedBillingProvider : BillingProviderPort {
    enum class Charge {
        APPROVE,
        DECLINE,

        /** 효과는 남기고 응답을 잃는다(Unknown). 조회는 승인을 본다. */
        LOSE_RESPONSE,

        /** 효과 없이 늘 Unknown. 조회는 NotFound. */
        UNKNOWN_NO_EFFECT,

        /** 효과 없이 첫 응답을 잃고(Unknown), 조회는 거절을 확정한다. */
        UNKNOWN_THEN_DECLINED,

        /** 효과를 남긴 뒤 [release] 까지 응답을 붙든다. */
        HOLD,

        /** 첫 요청은 PG 에 닿지 않는다(「보내지 못했음」, 효과 없음). 다음 요청은 승인된다. */
        NOT_SENT,
    }

    /** 취소 스크립트. 주문이 처음 취소될 때 [nextCancel] 대기열의 앞을 꺼내 묶는다(비면 완료). */
    enum class Cancel {
        COMPLETE,
        REJECT,

        /** 효과는 남기고 첫 응답만 잃는다. 조회는 완료를 보고, 다시 보내면 「이미 취소」를 조회로 확정한다. */
        LOSE_RESPONSE,

        /** 효과를 남긴 뒤 [releaseCancel] 까지 응답을 붙든다. */
        HOLD,
    }

    /** 빌키 발급 스크립트. 비면 [ISSUE] 다. */
    enum class Issue {
        /** 새 키를 발급한다. */
        ISSUE,

        /** 카드사 거절(키 없음). */
        REJECT,

        /** 키를 발급하고 응답을 잃는다(우리가 모르는 키가 PG 에 남는다). */
        LOSE_RESPONSE,

        /** 키를 발급한 뒤 [release] 까지 응답을 붙든다. */
        HOLD,
    }

    override val provider = BillingProvider.FAKE

    /** 이 대역이 선언하는 상점. 새 contract 의 scope 가 여기서 나온다. null 이면 어댑터가 없는 것과 같다. */
    @Volatile
    override var merchantScope: ProviderScope? = SCOPE

    /**
     * PG 의 시계. 승인·취소 시각을 여기서 찍고, 결제일자(KST 날짜)는 이 시각의 날짜다 — 늦게 승인돼 전송 날짜와 승인 날짜가 다른 경우를
     * 시험이 이 시계로 만든다.
     */
    @Volatile
    var clock: Clock = Clock.systemUTC()

    /** 이 대역이 선언하는 시험 결제 안내(모드로 추론하지 않는다). */
    @Volatile
    var notice: TestPaymentNotice? = TestPaymentNotice.SIMULATED_NO_CHARGE

    /** 빌키 발급 요청 수. */
    val issueRequests = AtomicInteger()

    /** 보낸 빌키 발급 요청의 주문번호(등록 id). 카드 정보는 담지 않는다. */
    val sentIssues = ConcurrentLinkedQueue<String>()

    /** PG 가 발급한 키(응답을 잃은 것 포함). */
    val issuedKeys = ConcurrentLinkedQueue<String>()
    val chargeRequests = AtomicInteger()
    val findRequests = AtomicInteger()
    val cancelRequests = AtomicInteger()
    val findCancelRequests = AtomicInteger()

    /** 취소 효과. 크기가 실제 취소 수다 — 같은 주문을 다른 금액으로 다시 취소하면 새 효과로 세어 드러난다. */
    val cancels = ConcurrentHashMap<CancelEffect, CancelCompleted>()

    /** 전송된 취소 요청. */
    val sentCancels = ConcurrentLinkedQueue<CancelRequest>()

    /** false 면 취소 효과는 남기되 조회는 NotFound 다. */
    @Volatile
    var cancelLookupVisible = true

    /** 승인 효과. 크기가 실제 승인 수다. */
    val approvals = ConcurrentHashMap<Effect, ChargeApproved>()

    /** 전송된 승인 요청(「보내지 못했음」 포함). 몇 번 보냈는지는 DB 가 아니라 여기서 본다. */
    val sentCharges = ConcurrentLinkedQueue<ChargeRequest>()

    /** 승인 조회 요청. 첫 전송 시각이 실리는지 본다. */
    val sentFinds = ConcurrentLinkedQueue<FindChargeRequest>()

    /** 취소 조회 요청. */
    val sentFindCancels = ConcurrentLinkedQueue<FindCancelRequest>()

    /** false 면 효과는 남기되 조회는 NotFound 다(PG 가 아직 승인을 못 보여 준다). */
    @Volatile
    var lookupVisible = true

    /** true 면 조회가 PG 에 닿지 못한 것처럼 불명이다(「없다」는 답과 가르는 시험). */
    @Volatile
    var lookupFails = false

    /** 망취소 요청 수와 보낸 요청. */
    val netCancelRequests = AtomicInteger()
    val sentNetCancels = ConcurrentLinkedQueue<NetCancelRequest>()

    /** null 이 아니면 망취소의 답을 이것으로 바꾼다(효과는 장부대로). 망취소 응답을 잃은 것(Unknown)을 시험이 만든다. */
    @Volatile
    var netCancelAnswer: NetCancelResult? = null

    /** 조회가 불릴 때마다 돈다. 조회하는 사이 다른 작업자가 끼어드는 것을 시험이 만든다. */
    @Volatile
    var onFindCharge: () -> Unit = {}

    /** 취소 조회가 불릴 때마다 돈다. 조회하는 사이 PG 장부가 바뀌는 것을 시험이 만든다. */
    @Volatile
    var onFindCancel: () -> Unit = {}

    private val callsInTransaction = ConcurrentLinkedQueue<String>()
    private val foreignScopeCalls = ConcurrentLinkedQueue<String>()

    private val nextCharges = ConcurrentLinkedQueue<Charge>()
    private val nextIssues = ConcurrentLinkedQueue<Issue>()
    private val chargeByOrder = ConcurrentHashMap<String, Charge>()
    private val reachedOrders = ConcurrentHashMap.newKeySet<String>()
    private val notSentOrders = ConcurrentHashMap.newKeySet<String>()
    private val nextCancels = ConcurrentLinkedQueue<Cancel>()
    private val cancelByOrder = ConcurrentHashMap<String, Cancel>()

    @Volatile
    private var cancelHeld = CountDownLatch(1)

    @Volatile
    private var cancelReleased = CountDownLatch(1)

    @Volatile
    private var held = CountDownLatch(1)

    @Volatile
    private var released = CountDownLatch(1)

    fun nextCharge(vararg scripts: Charge) = nextCharges.addAll(scripts)

    fun nextIssue(vararg scripts: Issue) = nextIssues.addAll(scripts)

    fun nextCancel(vararg scripts: Cancel) = nextCancels.addAll(scripts)

    fun awaitCancelHeld() = check(cancelHeld.await(10, TimeUnit.SECONDS)) { "HOLD 취소가 오지 않았습니다" }

    fun releaseCancel() = cancelReleased.countDown()

    /** HOLD 주문이 효과를 남기고 붙들릴 때까지 기다린다. */
    fun awaitHeld() = check(held.await(10, TimeUnit.SECONDS)) { "HOLD 주문이 오지 않았습니다" }

    fun release() = released.countDown()

    /** 트랜잭션 안 호출과, 선언한 상점과 다른 scope 의 요청(실제 어댑터처럼 보내지 않고 Unknown 으로 돌려준 것)이 없었는지 본다. */
    fun verifyNoCallInTransaction() {
        check(callsInTransaction.isEmpty()) { "PG 를 트랜잭션 안에서 불렀습니다: ${callsInTransaction.toList()}" }
        check(foreignScopeCalls.isEmpty()) { "선언한 상점과 다른 scope 로 PG 를 불렀습니다: ${foreignScopeCalls.toList()}" }
    }

    fun reset() {
        notice = TestPaymentNotice.SIMULATED_NO_CHARGE
        merchantScope = SCOPE
        clock = Clock.systemUTC()
        issueRequests.set(0)
        sentIssues.clear()
        issuedKeys.clear()
        chargeRequests.set(0)
        findRequests.set(0)
        approvals.clear()
        sentCharges.clear()
        sentFinds.clear()
        sentFindCancels.clear()
        lookupVisible = true
        lookupFails = false
        onFindCharge = {}
        onFindCancel = {}
        callsInTransaction.clear()
        foreignScopeCalls.clear()
        nextCharges.clear()
        nextIssues.clear()
        chargeByOrder.clear()
        reachedOrders.clear()
        notSentOrders.clear()
        cancelRequests.set(0)
        findCancelRequests.set(0)
        cancels.clear()
        sentCancels.clear()
        cancelLookupVisible = true
        nextCancels.clear()
        cancelByOrder.clear()
        netCancelRequests.set(0)
        sentNetCancels.clear()
        netCancelAnswer = null
        deleteRequests.set(0)
        deletedBillingKeys.clear()
        deleteUnknown = false
        onDeleteBillingKey = {}
        cancelReleased.countDown()
        cancelHeld = CountDownLatch(1)
        cancelReleased = CountDownLatch(1)
        released.countDown()
        held = CountDownLatch(1)
        released = CountDownLatch(1)
    }

    override fun testPaymentNotice(scope: ProviderScope) = notice

    override fun issueBillingKey(request: IssueBillingKeyRequest): BillingKeyIssueResult {
        outsideTransaction("issueBillingKey")
        if (foreign("issueBillingKey", request.scope)) {
            return BillingKeyIssueResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        issueRequests.incrementAndGet()
        sentIssues += request.orderId
        val script = nextIssues.poll() ?: Issue.ISSUE
        if (script == Issue.REJECT) return BillingKeyIssueResult.Rejected("INVALID_CARD")
        val key = "bk-" + UUID.randomUUID()
        issuedKeys += key
        return when (script) {
            Issue.LOSE_RESPONSE -> BillingKeyIssueResult.Unknown(ProviderUnknownReason.TIMEOUT)

            Issue.HOLD -> {
                held.countDown()
                check(released.await(10, TimeUnit.SECONDS)) { "HOLD 발급이 풀리지 않았습니다" }
                issued(key, request)
            }

            else -> issued(key, request)
        }
    }

    private fun issued(key: String, request: IssueBillingKeyRequest) =
        BillingKeyIssueResult.Issued(SecretText(key), MaskedCard("시험카드", "****" + request.card.last4, null))

    override fun charge(request: ChargeRequest): ChargeResult {
        outsideTransaction("charge")
        if (foreign("charge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        chargeRequests.incrementAndGet()
        sentCharges += request
        val script = chargeByOrder.computeIfAbsent(request.orderId) { nextCharges.poll() ?: Charge.APPROVE }
        if (script == Charge.NOT_SENT &&
            notSentOrders.add(request.orderId)
        ) {
            return ChargeNotSent(ProviderUnknownReason.CONNECTION)
        }
        // 페이플처럼 같은 주문번호의 두 번째 승인은 중복 거절이고 원 결과를 주지 않는다 — 어댑터는 불명으로 돌려준다
        if (!reachedOrders.add(request.orderId)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        return when (script) {
            Charge.APPROVE, Charge.NOT_SENT -> effect(request)

            Charge.DECLINE -> ChargeDeclined("REJECT_CARD_PAYMENT")

            Charge.LOSE_RESPONSE -> effect(request).let { ChargeUnknown(ProviderUnknownReason.CONNECTION) }

            Charge.UNKNOWN_NO_EFFECT, Charge.UNKNOWN_THEN_DECLINED -> ChargeUnknown(ProviderUnknownReason.TIMEOUT)

            Charge.HOLD -> effect(request).also {
                held.countDown()
                check(released.await(30, TimeUnit.SECONDS)) { "HOLD 주문이 풀리지 않았습니다" }
            }
        }
    }

    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        outsideTransaction("findCharge")
        if (foreign("findCharge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        findRequests.incrementAndGet()
        sentFinds += request
        onFindCharge()
        if (lookupFails) return ChargeUnknown(ProviderUnknownReason.SERVER_ERROR)
        // 실제 어댑터처럼 주문번호 + 결제일자로 찾는다. 응답을 못 받은 승인의 날짜를 모르니 전송 날짜·다음 날·전날을 본다(자정 경계)
        val sentOn = payDateOf(request.dispatchedAt)
        val canceled = cancels.keys.any { it.orderId == request.orderId }
        if (lookupVisible || canceled) {
            approvals.entries.firstOrNull {
                it.key.orderId == request.orderId &&
                    payDateOf(it.value.approvedAt) in setOf(sentOn, sentOn.plusDays(1), sentOn.minusDays(1))
            }?.let { return it.value.copy(canceled = canceled) }
        }
        return if (chargeByOrder[request.orderId] in setOf(Charge.DECLINE, Charge.UNKNOWN_THEN_DECLINED)) {
            ChargeDeclined("REJECT_CARD_PAYMENT")
        } else {
            ChargeLookupResult.NotFound
        }
    }

    override fun cancel(request: CancelRequest): CancelResult {
        outsideTransaction("cancel")
        if (foreign("cancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        cancelRequests.incrementAndGet()
        sentCancels += request
        // 원 승인의 결제일자가 다르면 PG 는 그 거래를 못 찾는다. 페이플은 「못 찾음」과 「이미 취소」가 같은 코드라 어댑터가 조회로 확정하고, 못 찾으면 불명이다
        if (approvalOn(request.orderId, request.approvedAt) ==
            null
        ) {
            return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val existing = cancels.entries.firstOrNull { it.key.orderId == request.orderId }
        if (existing != null) {
            // 이미 취소된 주문. 어댑터 계약대로 거절로 닫지 않고 조회로 확정한다
            return if (cancelLookupVisible && existing.key.amountKrw == request.amountKrw) {
                existing.value
            } else {
                CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
            }
        }
        val script = cancelByOrder.computeIfAbsent(request.orderId) { nextCancels.poll() ?: Cancel.COMPLETE }
        return when (script) {
            Cancel.COMPLETE -> cancelEffect(request)

            Cancel.REJECT -> CancelRejected("NOT_CANCELABLE_PAYMENT")

            Cancel.LOSE_RESPONSE -> cancelEffect(request).let { CancelUnknown(ProviderUnknownReason.CONNECTION) }

            Cancel.HOLD -> cancelEffect(request).also {
                cancelHeld.countDown()
                check(cancelReleased.await(30, TimeUnit.SECONDS)) { "HOLD 취소가 풀리지 않았습니다" }
            }
        }
    }

    override fun findCancel(request: FindCancelRequest): CancelLookupResult {
        outsideTransaction("findCancel")
        if (foreign("findCancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        findCancelRequests.incrementAndGet()
        sentFindCancels += request
        val visible = cancelLookupVisible
        onFindCancel()
        if (!visible || approvalOn(request.orderId, request.approvedAt) == null) return CancelLookupResult.NotFound
        val found = cancels.entries.firstOrNull { it.key.orderId == request.orderId }
            ?: return CancelLookupResult.NotFound
        // 실제 어댑터처럼 금액이 기대와 다른 취소는 완료로 확정하지 않는다
        if (found.key.amountKrw != request.amountKrw) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        return found.value
    }

    override fun netCancel(request: NetCancelRequest): NetCancelResult {
        outsideTransaction("netCancel")
        if (foreign(
                "netCancel",
                request.scope,
            )
        ) {
            return NetCancelResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        netCancelRequests.incrementAndGet()
        sentNetCancels += request
        val approval = approvals.keys.firstOrNull { it.orderId == request.orderId }
        val natural = when {
            approval == null -> NetCancelResult.NotFound

            cancels.keys.any { it.orderId == request.orderId } -> NetCancelResult.AlreadyCanceled

            else -> {
                cancels.computeIfAbsent(CancelEffect(approval.orderId, approval.amountKrw)) {
                    CancelCompleted("tx-" + UUID.randomUUID(), clock.instant())
                }
                NetCancelResult.Canceled
            }
        }
        return netCancelAnswer ?: natural
    }

    /** 빌링키 삭제 요청 수와 지운 키. [deleteUnknown] 이면 지우지 않고 Unknown 이다. */
    val deleteRequests = AtomicInteger()
    val deletedBillingKeys = ConcurrentLinkedQueue<String>()

    @Volatile
    var deleteUnknown = false

    /** 삭제 요청이 PG 에 닿아 아직 처리되기 전에 한 번 돈다. 그 사이 같은 카드를 다시 등록하는 것을 시험이 만든다. */
    @Volatile
    var onDeleteBillingKey: () -> Unit = {}

    override fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult {
        outsideTransaction("deleteBillingKey")
        if (foreign("deleteBillingKey", request.scope)) {
            return DeleteBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        deleteRequests.incrementAndGet()
        val hook = onDeleteBillingKey
        onDeleteBillingKey = {}
        hook()
        if (deleteUnknown) return DeleteBillingKeyResult.Unknown(ProviderUnknownReason.TIMEOUT)
        deletedBillingKeys += request.billingKey.reveal()
        return DeleteBillingKeyResult.Deleted
    }

    private fun cancelEffect(request: CancelRequest): CancelCompleted =
        cancels.computeIfAbsent(CancelEffect(request.orderId, request.amountKrw)) {
            CancelCompleted("tx-" + UUID.randomUUID(), clock.instant())
        }

    private fun effect(request: ChargeRequest): ChargeApproved =
        approvals.computeIfAbsent(Effect(request.orderId, request.amountKrw)) {
            val paymentKey = "pay-" + UUID.randomUUID()
            ChargeApproved(paymentKey, clock.instant(), request.amountKrw, "https://pg.test/receipts/$paymentKey")
        }

    /** [approvedAt] 의 결제일자(KST)에 승인된 그 주문. 취소·취소 조회의 열쇠다. */
    private fun approvalOn(orderId: String, approvedAt: Instant): ChargeApproved? = approvals.entries.firstOrNull {
        it.key.orderId == orderId && payDateOf(it.value.approvedAt) == payDateOf(approvedAt)
    }?.value

    private fun outsideTransaction(call: String) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return
        callsInTransaction += call
        error("PG 호출 $call 이 트랜잭션 안에서 불렸습니다")
    }

    /** 실제 어댑터와 같은 계약: 요청 scope 가 [merchantScope] 와 다르면 보내지 않는다. 선언이 없으면(null) 어댑터가 없는 것과 같아 보지 않는다. */
    private fun foreign(call: String, scope: ProviderScope): Boolean {
        val own = merchantScope ?: return false
        if (scope == own) return false
        foreignScopeCalls += "$call(${scope.merchantId})"
        return true
    }

    data class Effect(val orderId: String, val amountKrw: Long)

    companion object {
        fun payDateOf(at: Instant): LocalDate = LocalDate.ofInstant(at, BillingAnchor.SEOUL)

        /** 설정의 어떤 기본값과도 다른 상점 id — contract 가 설정이 아니라 어댑터의 상점을 쓰는지 드러난다. */
        val SCOPE = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "scripted-mid")
    }

    data class CancelEffect(val orderId: String, val amountKrw: Long)
}

/** 시험이 tick 도중에 앞당길 수 있는 시계. */
class SteppedClock(@Volatile var now: Instant) : Clock() {
    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this
}

/** 시험이 집행 대상 공간을 더한다. 운영 기본값처럼 비어 시작한다. */
class EnforcedBillingWorkspaces {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun enforce(workspaceId: String) {
        ids += workspaceId
    }

    fun release(workspaceId: String) {
        ids -= workspaceId
    }

    companion object {
        /** 어느 공간과도 같지 않은 id. 목록에서 한 공간을 뺀 뒤에도 목록이 비지 않게(결제 기능이 켜진 채로) 둘 때 쓴다. */
        const val OTHER_WORKSPACE_ID = "ZZZZZZZZZZZZZ"
    }
}

/** 시험이 운영자(`billing.operator-user-ids`)를 더한다. 운영 기본값처럼 비어 시작한다. */
class BillingOperators {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun allow(userId: String) {
        ids += userId
    }
}

@TestConfiguration
class BillingTestConfig {
    @Bean
    fun scriptedBillingProvider(): ScriptedBillingProvider = ScriptedBillingProvider()

    @Bean
    fun enforcedBillingWorkspaces(): EnforcedBillingWorkspaces = EnforcedBillingWorkspaces()

    @Bean
    fun billingOperators(): BillingOperators = BillingOperators()

    /** 결제 사건을 시험이 읽게 PostHog 어댑터 대신 받는다(컨텍스트 하나에 빈 하나라 컨텍스트가 갈리지 않는다). */
    @Bean
    @Primary
    fun recordedProductEvents(): RecordedProductEvents = RecordedProductEvents()

    /** 실행 tick 깨우기를 시험이 센다. 실제 어댑터는 풀에서 tick 을 돌려 시험이 직접 부르는 tick 과 겨룬다. */
    @Bean
    @Primary
    fun recordedBillingWakes(): RecordedBillingWakes = RecordedBillingWakes()

    /**
     * 집행 목록·운영자 목록만 시험이 바꿀 수 있는 집합으로 갈아 끼운다. `@DynamicPropertySource` 없이 공간 id(TSID)를 넣으려는 것이고 나머지는
     * 설정 기본값이다(시험 yml 의 `billing.*` 는 fake 어댑터 스위치뿐이라 잃는 값이 없다).
     */
    @Bean
    @Primary
    fun testBillingProperties(enforced: EnforcedBillingWorkspaces, operators: BillingOperators) =
        com.heymoa.shared.infra.BillingProperties(enforcedWorkspaceIds = enforced.ids, operatorUserIds = operators.ids)
}

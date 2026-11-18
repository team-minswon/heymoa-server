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

/** 나이스페이 모양의 시험 PG 입니다. 멱등키가 없고, PG 에 닿은 같은 주문번호의 두 번째 승인은 원 결과를 돌려주지 않고 불명입니다([resend] 로 바꿉니다). */
class ScriptedBillingProvider : BillingProviderPort {
    enum class Charge {
        APPROVE,
        DECLINE,

        DECLINE_RETRYABLE,

        LOSE_RESPONSE,

        UNKNOWN_NO_EFFECT,

        UNKNOWN_THEN_DECLINED,

        HOLD,

        NOT_SENT,
    }

    enum class Resend {
        APPROVE,
        DECLINE,
        NOT_SENT,
    }

    enum class Cancel {
        COMPLETE,
        REJECT,

        LOSE_RESPONSE,

        HOLD,
    }

    enum class Issue {
        ISSUE,

        REJECT,

        LOSE_RESPONSE,

        HOLD,
    }

    override val provider = BillingProvider.FAKE

    @Volatile
    override var merchantScope: ProviderScope? = SCOPE

    @Volatile
    var clock: Clock = Clock.systemUTC()

    @Volatile
    var notice: TestPaymentNotice? = TestPaymentNotice.SIMULATED_NO_CHARGE

    val issueRequests = AtomicInteger()

    val sentIssues = ConcurrentLinkedQueue<String>()

    val issuedKeys = ConcurrentLinkedQueue<String>()
    val chargeRequests = AtomicInteger()
    val findRequests = AtomicInteger()
    val cancelRequests = AtomicInteger()
    val findCancelRequests = AtomicInteger()

    val cancels = ConcurrentHashMap<CancelEffect, CancelCompleted>()

    val sentCancels = ConcurrentLinkedQueue<CancelRequest>()

    @Volatile
    var cancelLookupVisible = true

    val approvals = ConcurrentHashMap<Effect, ChargeApproved>()

    val sentCharges = ConcurrentLinkedQueue<ChargeRequest>()

    val sentFinds = ConcurrentLinkedQueue<FindChargeRequest>()

    val sentFindCancels = ConcurrentLinkedQueue<FindCancelRequest>()

    @Volatile
    var lookupVisible = true

    @Volatile
    var lookupFails = false

    val netCancelRequests = AtomicInteger()
    val sentNetCancels = ConcurrentLinkedQueue<NetCancelRequest>()

    @Volatile
    var netCancelAnswer: NetCancelResult? = null

    @Volatile
    var onFindCharge: () -> Unit = {}

    @Volatile
    var onFindCancel: () -> Unit = {}

    @Volatile
    var onNetCancel: () -> Unit = {}

    @Volatile
    var resend: Resend? = null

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

    fun awaitHeld() = check(held.await(10, TimeUnit.SECONDS)) { "HOLD 주문이 오지 않았습니다" }

    fun release() = released.countDown()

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
        onNetCancel = {}
        resend = null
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
        if (!reachedOrders.add(request.orderId)) return resent(request)
        return when (script) {
            Charge.APPROVE, Charge.NOT_SENT -> effect(request)

            Charge.DECLINE -> ChargeDeclined("REJECT_CARD_PAYMENT")

            Charge.DECLINE_RETRYABLE -> ChargeDeclined("3095", retryable = true)

            Charge.LOSE_RESPONSE -> effect(request).let { ChargeUnknown(ProviderUnknownReason.CONNECTION) }

            Charge.UNKNOWN_NO_EFFECT, Charge.UNKNOWN_THEN_DECLINED -> ChargeUnknown(ProviderUnknownReason.TIMEOUT)

            Charge.HOLD -> effect(request).also {
                held.countDown()
                check(released.await(30, TimeUnit.SECONDS)) { "HOLD 주문이 풀리지 않았습니다" }
            }
        }
    }

    private fun resent(request: ChargeRequest): ChargeResult = when (resend) {
        Resend.APPROVE -> effect(request)
        Resend.DECLINE -> ChargeDeclined("3095", retryable = true)
        Resend.NOT_SENT -> ChargeNotSent(ProviderUnknownReason.CONNECTION)
        null -> ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
    }

    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        outsideTransaction("findCharge")
        if (foreign("findCharge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        findRequests.incrementAndGet()
        sentFinds += request
        onFindCharge()
        if (lookupFails) return ChargeUnknown(ProviderUnknownReason.SERVER_ERROR)
        val sentOn = payDateOf(request.dispatchedAt)
        val canceled = cancels.keys.any { it.orderId == request.orderId }
        if (lookupVisible || canceled) {
            approvals.entries.firstOrNull {
                it.key.orderId == request.orderId &&
                    payDateOf(it.value.approvedAt) in setOf(sentOn, sentOn.plusDays(1), sentOn.minusDays(1))
            }?.let { return it.value.copy(canceled = canceled) }
        }
        return if (chargeByOrder[request.orderId] in
            setOf(Charge.DECLINE, Charge.DECLINE_RETRYABLE, Charge.UNKNOWN_THEN_DECLINED)
        ) {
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
        if (approvalOn(request.orderId, request.approvedAt)?.paymentKey != request.paymentKey) {
            return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val existing = cancels.entries.firstOrNull { it.key.orderId == request.orderId }
        if (existing != null) {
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
        val approval = approvalOn(request.orderId, request.approvedAt)
        if (!visible || approval == null) return CancelLookupResult.NotFound
        if (approval.paymentKey != request.paymentKey) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val found = cancels.entries.firstOrNull { it.key.orderId == request.orderId }
            ?: return CancelLookupResult.NotFound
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
        onNetCancel()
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

    val deleteRequests = AtomicInteger()
    val deletedBillingKeys = ConcurrentLinkedQueue<String>()

    @Volatile
    var deleteUnknown = false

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

    private fun approvalOn(orderId: String, approvedAt: Instant): ChargeApproved? = approvals.entries.firstOrNull {
        it.key.orderId == orderId && payDateOf(it.value.approvedAt) == payDateOf(approvedAt)
    }?.value

    private fun outsideTransaction(call: String) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return
        callsInTransaction += call
        error("PG 호출 $call 이 트랜잭션 안에서 불렸습니다")
    }

    private fun foreign(call: String, scope: ProviderScope): Boolean {
        val own = merchantScope ?: return false
        if (scope == own) return false
        foreignScopeCalls += "$call(${scope.merchantId})"
        return true
    }

    data class Effect(val orderId: String, val amountKrw: Long)

    companion object {
        fun payDateOf(at: Instant): LocalDate = LocalDate.ofInstant(at, BillingAnchor.SEOUL)

        val SCOPE = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "scripted-mid")
    }

    data class CancelEffect(val orderId: String, val amountKrw: Long)
}

class SteppedClock(@Volatile var now: Instant) : Clock() {
    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this
}

class EnforcedBillingWorkspaces {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun enforce(workspaceId: String) {
        ids += workspaceId
    }

    fun release(workspaceId: String) {
        ids -= workspaceId
    }

    companion object {
        const val OTHER_WORKSPACE_ID = "ZZZZZZZZZZZZZ"
    }
}

@TestConfiguration
class BillingTestConfig {
    @Bean
    fun scriptedBillingProvider(): ScriptedBillingProvider = ScriptedBillingProvider()

    @Bean
    fun enforcedBillingWorkspaces(): EnforcedBillingWorkspaces = EnforcedBillingWorkspaces()

    @Bean
    @Primary
    fun recordedProductEvents(): RecordedProductEvents = RecordedProductEvents()

    @Bean
    @Primary
    fun recordedBillingWakes(): RecordedBillingWakes = RecordedBillingWakes()

    @Bean
    @Primary
    fun testBillingProperties(enforced: EnforcedBillingWorkspaces) =
        com.heymoa.shared.infra.BillingProperties(enforcedWorkspaceIds = enforced.ids)
}

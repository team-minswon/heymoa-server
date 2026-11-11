package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingProductView
import com.heymoa.billing.application.dto.WorkspaceBillingResult
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 공간 요금제 조회(멤버 누구나). 집행 대상이 아니면 `enforced=false` 만 준다. root 가 없으면 FREE 로 답하고 **만들지 않는다**.
 * 진행 중 등록은 내 것이면 id 를, 남의 것이면 「팀의 구독 처리 중」 사실만 준다. 청구 상세(수단 표시값·최신 시도·버전)는 ADMIN 만이다.
 */
@Service
class GetWorkspaceBillingService(
    private val access: WorkspaceAccessHandler,
    private val subscriptions: SubscriptionRepository,
    private val contracts: ContractRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val setups: SetupRepository,
    private val grants: EntitlementGrantRepository,
    private val registry: BillingProviderRegistry,
    private val refunds: RefundRepository,
    private val usage: RecordingUsageRepository,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): WorkspaceBillingResult {
        val member = access.requireMember(workspaceId, userId)
        if (!properties.enforces(workspaceId)) return WorkspaceBillingResult(workspaceId, enforced = false)
        val isAdmin = member.role == WorkspaceMemberRole.ADMIN
        val now = clock.instant()
        val root = subscriptions.findByWorkspaceId(workspaceId)
        val subscriptionId = root?.id
        val contract = root?.activeContractId?.let(contracts::findById)
        // 계약 전에는 새 계약이 받을 상점(기본 PG 어댑터의 scope)으로 안내한다
        val notice = (contract?.scope ?: registry.contractScopeFor(properties.defaultProvider))?.testPaymentNotice
        val effective = subscriptionId?.let { grants.findEffective(it, now) }.orEmpty()
        // 미납 유예(GRACE)도 유료 권한이다. 승인된 PAID 가 있으면 그것을 먼저 보인다
        val paid = effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.GRACE }
        val setup = subscriptionId?.let(setups::findInProgressBySubscriptionId)
        val openCycle = subscriptionId?.let(cycles::findOpenBySubscriptionId)
        val latest = openCycle?.id?.let(attempts::findAllByCycleId)?.lastOrNull()
        val method = subscriptionId?.let(methods::findActiveBySubscriptionId)
        val unsettled = subscriptionId?.let(attempts::existsUnsettledBySubscriptionId) ?: false
        val status = root?.status ?: SubscriptionStatus.FREE
        val currentPayment = root?.currentPaidCycleId?.let(attempts::findAllByCycleId)
            ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }

        val actions = if (!isAdmin) {
            emptyList()
        } else {
            buildList {
                when {
                    setup != null && setup.actorUserId != userId -> add(BillingAction.REFRESH_STATUS)

                    setup?.status == SetupStatus.CREATED -> add(BillingAction.CANCEL_SETUP)

                    setup?.status == SetupStatus.AUTHORIZED -> addAll(
                        listOf(BillingAction.CONTINUE_SETUP, BillingAction.CANCEL_SETUP),
                    )

                    setup != null || unsettled -> add(BillingAction.REFRESH_STATUS)

                    else -> {
                        if (latest?.status == AttemptStatus.FAILED && method?.payerUserId == userId) {
                            add(BillingAction.RETRY_PAYMENT)
                        }
                        if (paid == null && (status == SubscriptionStatus.FREE || status == SubscriptionStatus.ENDED)) {
                            add(BillingAction.START_PURCHASE)
                        }
                        addAll(afterPurchaseActions(root, method, currentPayment, userId, now))
                    }
                }
            }
        }
        return WorkspaceBillingResult(
            workspaceId = workspaceId,
            enforced = true,
            status = status,
            product = BillingProductView(
                planCode = properties.plan.code,
                policyVersion = properties.plan.policyVersion,
                amountKrw = properties.plan.amountKrw,
                currency = PlanSnapshot.KRW,
                recordingAllowanceMinutes = null,
                freeRecordingAllowanceMinutes = properties.free.recordingAllowanceMinutes,
                agreementVersion = properties.agreementVersion,
                testPaymentNotice = notice,
            ),
            currentPeriod = root?.currentPeriod,
            cancelAtPeriodEnd = root?.cancelAtPeriodEnd ?: false,
            entitlement = paid?.let {
                BillingEntitlementView(
                    it.sourceKind,
                    root?.planCode ?: properties.plan.code,
                    it.recordingAllowanceMs?.div(MS_PER_MINUTE),
                    BillingPeriod(it.startsAt, it.endsAt),
                )
            } ?: BillingEntitlementView(
                GrantSourceKind.FREE,
                properties.free.code,
                properties.free.recordingAllowanceMinutes,
                null,
            ),
            mySetupId = setup?.takeIf { it.actorUserId == userId }?.id,
            teamSetupInProgress = setup != null && setup.actorUserId != userId,
            latestAttemptStatus = latest?.status,
            allowedActions = actions,
            detail = if (isAdmin && root != null) {
                BillingAdminDetail(
                    subscriptionVersion = root.version,
                    openCycleId = openCycle?.id,
                    latestAttempt = latest?.let { BillingSetupViewHandler.summaryOf(it, null) },
                    refundedAttempt = refunds.findLatestBySubscriptionId(requireNotNull(root.id))?.let { refund ->
                        attempts.findById(refund.paymentAttemptId)?.let {
                            BillingSetupViewHandler.summaryOf(it, refund)
                        }
                    },
                    methodVersion = method?.methodVersion,
                    maskedCard = method?.maskedCard,
                    methodPayerIsMe = method?.payerUserId == userId,
                    currentPaymentId = currentPayment?.id,
                    methodId = method?.id,
                )
            } else {
                null
            },
        )
    }

    /**
     * 구매 이후 명령(APP-1559). 화면 분기용이고 서버가 명령마다 다시 검사한다 — 환불의 사용량 조건은 여기서 보지 않는다(명령이 409
     * `BILLING_REFUND_NOT_ALLOWED` 로 답한다). 녹음 진행 중 조건은 명령과 같게 본다.
     */
    private fun afterPurchaseActions(
        root: Subscription?,
        method: PaymentMethod?,
        currentPayment: PaymentAttempt?,
        userId: String,
        now: Instant,
    ): List<BillingAction> = buildList {
        if (root == null) return@buildList
        val inPeriod = root.status == SubscriptionStatus.ACTIVE && !root.renewalDueAt(now)
        val live = (root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd) ||
            root.status == SubscriptionStatus.PAST_DUE
        if (inPeriod && !root.cancelAtPeriodEnd) add(BillingAction.CANCEL_SUBSCRIPTION)
        if (inPeriod && root.cancelAtPeriodEnd && root.acceptNewGrants && method?.payerUserId == userId) {
            add(BillingAction.RESUME_SUBSCRIPTION)
        }
        if (root.status == SubscriptionStatus.ACTIVE || root.status == SubscriptionStatus.PAST_DUE) {
            add(BillingAction.CHANGE_CARD)
        }
        val paidAt = currentPayment?.completedAt
        if (paidAt != null && now < paidAt + properties.refund.window &&
            refunds.findEffectSlotByAttemptId(requireNotNull(currentPayment.id)) == null &&
            usage.countOpenRecordingsByWorkspaceId(root.workspaceId) == 0L
        ) {
            add(BillingAction.REQUEST_REFUND)
        }
        if (method != null && method.keyDeletionRequestedAt == null && !live) add(BillingAction.DELETE_PAYMENT_METHOD)
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L
    }
}

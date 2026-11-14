package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingProductView
import com.heymoa.billing.application.dto.WorkspaceBillingResult
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.GrantSourceKind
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
 * 공간 요금제 조회(멤버 누구나). 결제 화면을 보여 줄 공간(판매 가능([BillingProviderRegistry.sellable])이거나 계약이 붙은 root — 구매를
 * 시작한 적이 있다)이 아니면 `enforced=false` 만 준다. 목록에서 뺀 유료 공간도 조회·해지·재개가 되도록 전체를 주되, 새 구매(`START_PURCHASE`)는
 * 판매 가능한 공간에만 준다. root 가 없으면 FREE 로 답하고 **만들지 않는다**.
 * 진행 중 등록은 내 것이면 id 를, 남의 것이면 「팀의 구독 처리 중」 사실만 준다. 최신 시도의 상태 값(`latestAttemptStatus`)과 「팀의 구독 처리
 * 중」 사실은 멤버에게도 준다(화면이 「확인 중」을 보인다). 금액·카드·결제 id 가 든 청구 상세(수단 표시값·최신 시도 요약·버전)는 ADMIN 만이다.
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
    private val renewals: RenewSubscriptionHandler,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): WorkspaceBillingResult {
        val member = access.requireMember(workspaceId, userId)
        val purchasable = registry.sellable(workspaceId)
        val root = subscriptions.findByWorkspaceId(workspaceId)
        if (!purchasable && root?.activeContractId == null) return WorkspaceBillingResult(workspaceId, enforced = false)
        val isAdmin = member.role == WorkspaceMemberRole.ADMIN
        val now = clock.instant()
        val subscriptionId = root?.id
        val contract = root?.activeContractId?.let(contracts::findById)
        // 계약 전에는 새 계약이 받을 상점(기본 PG 어댑터의 scope)으로 안내한다
        val notice = (contract?.scope ?: registry.contractScopeFor(properties.defaultProvider))
            ?.let(registry::testPaymentNoticeFor)
        val effective = subscriptionId?.let { grants.findEffective(it, now) }.orEmpty()
        // 결과 대기 지급(RENEWAL_PENDING — 갱신 승인 결과를 기다리는 동안)도 유료 권한이다. 승인된 PAID 가 있으면 그것을 먼저 보인다
        val paid = effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.RENEWAL_PENDING }
        // 기간 끝과 갱신 tick 사이의 틈도 갱신 대기다(녹음 시작이 그 자리에서 회차를 연다)
        val gapPeriod = root?.takeIf { paid == null && renewals.awaitsOpening(it, now) }?.nextPeriod()
        val setup = subscriptionId?.let(setups::findInProgressBySubscriptionId)
        val openCycle = subscriptionId?.let(cycles::findOpenBySubscriptionId)
        val latest = openCycle?.id?.let(attempts::findAllByCycleId)?.lastOrNull()
        val method = subscriptionId?.let(methods::findActiveBySubscriptionId)
        val unsettled = subscriptionId?.let(attempts::existsUnsettledBySubscriptionId) ?: false
        val inProgress =
            subscriptionId?.let { attempts.existsUnsettledBySubscriptionId(it, includeManualReview = false) }
                ?: false
        val status = root?.status ?: SubscriptionStatus.FREE
        val currentPayment = root?.currentPaidCycleId?.let(attempts::findAllByCycleId)
            ?.singleOrNull { it.status == AttemptStatus.SUCCEEDED }

        val actions = if (!isAdmin) {
            emptyList()
        } else {
            buildList {
                when {
                    setup != null && setup.actorUserId != userId -> add(BillingAction.REFRESH_STATUS)

                    setup?.status == SetupStatus.CREATED -> addAll(
                        listOf(BillingAction.CONTINUE_SETUP, BillingAction.CANCEL_SETUP),
                    )

                    setup != null || unsettled -> {
                        add(BillingAction.REFRESH_STATUS)
                        // 수동 확인만 남았거나 갱신 결과를 기다리는 중이면 해지 예약은 받는다(해지 명령과 같은 조건). 재개·구매·카드 교체는 막는다
                        val awaitingRenewal = root?.awaitingRenewal(now, openCycle) == true
                        // 미납 유예의 해지는 그 자리 종료라 결과를 모르는 시도·수동 확인이 있으면 받지 않는다(해지 명령과 같은 조건)
                        if (setup == null && (!inProgress || awaitingRenewal) &&
                            root?.status != SubscriptionStatus.PAST_DUE &&
                            cancellable(root, now, openCycle)
                        ) {
                            add(BillingAction.CANCEL_SUBSCRIPTION)
                        }
                    }

                    else -> {
                        if (purchasable && paid == null &&
                            (status == SubscriptionStatus.FREE || status == SubscriptionStatus.ENDED)
                        ) {
                            add(BillingAction.START_PURCHASE)
                        }
                        addAll(afterPurchaseActions(root, method, openCycle, now))
                    }
                }
            }
        }
        return WorkspaceBillingResult(
            workspaceId = workspaceId,
            enforced = true,
            status = status,
            closedReason = root?.closedReason,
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
            pastDueEndsAt = root?.pastDueEndsAt,
            entitlement = paid?.let {
                BillingEntitlementView(
                    it.sourceKind,
                    root?.planCode ?: properties.plan.code,
                    it.recordingAllowanceMs?.div(MS_PER_MINUTE),
                    BillingPeriod(it.startsAt, it.endsAt),
                )
            } ?: gapPeriod?.let {
                BillingEntitlementView(
                    GrantSourceKind.RENEWAL_PENDING,
                    root?.planCode ?: properties.plan.code,
                    null,
                    it,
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
                    nextChargeAmountKrw = root.takeIf {
                        it.status in PAYING && renewalEndReason(it, properties) == null
                    }?.let { agreedPlanOf(it, cycles)?.amountKrw },
                )
            } else {
                null
            },
        )
    }

    /** 구매 이후 명령(APP-1559). 화면 분기용이고 서버가 명령마다 다시 검사한다. 환불은 문의로만 받아 여기 없다. */
    private fun afterPurchaseActions(root: Subscription?, method: PaymentMethod?, openCycle: Cycle?, now: Instant) =
        buildList {
            if (root == null) return@buildList
            val inPeriod = root.status == SubscriptionStatus.ACTIVE && !root.renewalDueAt(now)
            val live = root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd
            if (cancellable(root, now, openCycle)) add(BillingAction.CANCEL_SUBSCRIPTION)
            // 재개 명령과 같은 조건 — 카드 등록자가 아직 ADMIN 이면 ADMIN 누구나
            if (inPeriod && root.cancelAtPeriodEnd && root.acceptNewGrants && method != null &&
                access.isAdmin(root.workspaceId, method.payerUserId)
            ) {
                add(BillingAction.RESUME_SUBSCRIPTION)
            }
            // 미납 유예 중에는 카드 등록이 열린 갱신을 바로 다시 청구한다(APP-1623)
            if (root.status in PAYING) add(BillingAction.CHANGE_CARD)
            if (method != null && method.keyDeletionRequestedAt == null && !live) {
                add(BillingAction.DELETE_PAYMENT_METHOD)
            }
        }

    /** 해지 명령과 같은 조건 — 기간 안이거나 갱신 결과를 기다리는 ACTIVE 이고 아직 예약하지 않았다. 미납 유예(PAST_DUE)는 그 자리에서 끝낸다. */
    private fun cancellable(root: Subscription?, now: Instant, openCycle: Cycle?): Boolean {
        if (root?.status == SubscriptionStatus.PAST_DUE) return true
        return root != null && root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd &&
            (!root.renewalDueAt(now) || root.awaitingRenewal(now, openCycle))
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L

        /** 다음 청구가 있는 구독 상태. 미납 유예 중에도 카드를 다시 등록하면 같은 금액을 청구한다. */
        private val PAYING = setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
    }
}

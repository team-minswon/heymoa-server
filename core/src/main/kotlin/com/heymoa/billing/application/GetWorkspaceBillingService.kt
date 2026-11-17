package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingProductView
import com.heymoa.billing.application.dto.WorkspaceBillingResult
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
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
        val notice = (contract?.scope ?: registry.contractScopeFor(properties.defaultProvider))
            ?.let(registry::testPaymentNoticeFor)
        val effective = subscriptionId?.let { grants.findEffective(it, now) }.orEmpty()
        val paid = effective.firstOrNull { it.sourceKind == GrantSourceKind.PAID }
            ?: effective.firstOrNull { it.sourceKind == GrantSourceKind.RENEWAL_PENDING }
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
                        val awaitingRenewal = root?.awaitingRenewal(now, openCycle) == true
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
            entitlement = entitlementOf(root, paid, gapPeriod),
            mySetupId = setup?.takeIf { it.actorUserId == userId }?.id,
            teamSetupInProgress = setup != null && setup.actorUserId != userId,
            latestAttemptStatus = latest?.status,
            allowedActions = actions,
            detail = root?.takeIf {
                isAdmin
            }?.let { adminDetailOf(it, userId, openCycle, latest, method, currentPayment) },
        )
    }

    private fun entitlementOf(root: Subscription?, paid: EntitlementGrant?, gapPeriod: BillingPeriod?) = paid?.let {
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
    )

    private fun adminDetailOf(
        root: Subscription,
        userId: String,
        openCycle: Cycle?,
        latest: PaymentAttempt?,
        method: PaymentMethod?,
        currentPayment: PaymentAttempt?,
    ) = BillingAdminDetail(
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

    private fun afterPurchaseActions(root: Subscription?, method: PaymentMethod?, openCycle: Cycle?, now: Instant) =
        buildList {
            if (root == null) return@buildList
            val inPeriod = root.status == SubscriptionStatus.ACTIVE && !root.renewalDueAt(now)
            val live = root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd
            if (cancellable(root, now, openCycle)) add(BillingAction.CANCEL_SUBSCRIPTION)
            if (inPeriod && root.cancelAtPeriodEnd && root.acceptNewGrants && method != null &&
                access.isAdmin(root.workspaceId, method.payerUserId)
            ) {
                add(BillingAction.RESUME_SUBSCRIPTION)
            }
            if (root.status in PAYING) add(BillingAction.CHANGE_CARD)
            if (method != null && method.keyDeletionRequestedAt == null && !live) {
                add(BillingAction.DELETE_PAYMENT_METHOD)
            }
        }

    private fun cancellable(root: Subscription?, now: Instant, openCycle: Cycle?): Boolean {
        if (root?.status == SubscriptionStatus.PAST_DUE) return true
        return root != null && root.status == SubscriptionStatus.ACTIVE && !root.cancelAtPeriodEnd &&
            (!root.renewalDueAt(now) || root.awaitingRenewal(now, openCycle))
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L

        private val PAYING = setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
    }
}

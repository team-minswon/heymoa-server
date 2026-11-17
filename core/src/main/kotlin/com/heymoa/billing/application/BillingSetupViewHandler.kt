package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAttemptSummary
import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import org.springframework.stereotype.Component

@Component
class BillingSetupViewHandler(
    private val attempts: PaymentAttemptRepository,
    private val cycles: CycleRepository,
    private val grants: EntitlementGrantRepository,
    private val contracts: ContractRepository,
    private val refunds: RefundRepository,
) {
    fun statusOf(setup: Setup, workspaceId: String, accessLost: Boolean): BillingSetupStatusResult {
        val cycleId = setup.purchaseCycleId ?: chargedByReplaceCycleId(setup)
        val cycleAttempts = cycleId
            ?.takeIf { setup.status == SetupStatus.ISSUED }
            ?.let(attempts::findAllByCycleId)
            .orEmpty()
        val origin = cycleAttempts.firstOrNull { it.paymentMethodId == setup.issuedMethodId }
        val latest = cycleAttempts.lastOrNull()
        val grant = origin?.takeIf { it.status == AttemptStatus.SUCCEEDED }
            ?.let { grants.findBySourcePaymentAttemptId(requireNotNull(it.id)) }
        val originRefund = origin?.takeIf {
            it.status == AttemptStatus.SUCCEEDED
        }?.id?.let(refunds::findLatestByAttemptId)
        val view = viewOf(setup, origin, grant != null, originRefund)
        if (accessLost) {
            return BillingSetupStatusResult(
                setupId = requireNotNull(setup.id), workspaceId = null, purpose = setup.purpose,
                setupStatus = setup.status, stage = SetupStage.ACCESS_LOST, status = view.progress,
                allowedActions = emptyList(), pollAfterSeconds = null, amountKrw = null, provider = null,
                planCode = null, testPaymentNotice = null,
                failureCode = null, originAttempt = null, latestAttempt = null, paidPeriod = null,
            )
        }
        return BillingSetupStatusResult(
            setupId = requireNotNull(setup.id),
            workspaceId = workspaceId,
            purpose = setup.purpose,
            setupStatus = setup.status,
            stage = view.stage,
            status = view.progress,
            allowedActions = view.actions,
            pollAfterSeconds = view.pollAfterSeconds,
            amountKrw = setup.plan.amountKrw,
            provider = contracts.findById(setup.contractId)?.scope?.provider,
            planCode = setup.plan.planCode,
            testPaymentNotice = setup.plan.testPaymentNotice,
            failureCode = setup.failureCode,
            originAttempt = origin?.let { summaryOf(it, originRefund) },
            latestAttempt = latest?.let { summaryOf(it, if (it.id == origin?.id) originRefund else null) },
            paidPeriod = grant?.let { BillingPeriod(it.startsAt, it.endsAt) },
        )
    }

    private fun chargedByReplaceCycleId(setup: Setup): String? {
        if (setup.purpose != SetupPurpose.REPLACE || setup.status != SetupStatus.ISSUED) return null
        val registeredAt = setup.createdAt ?: return null
        return attempts.findAllBySubscriptionId(setup.subscriptionId, RECENT_ATTEMPTS)
            .filter { it.paymentMethodId == setup.issuedMethodId }
            .map { it.cycleId }
            .distinct()
            .firstOrNull { cycles.findById(it)?.createdAt?.isBefore(registeredAt) == true }
    }

    private data class View(
        val stage: SetupStage,
        val progress: SetupProgress,
        val actions: List<BillingAction>,
        val pollAfterSeconds: Int? = null,
    )

    private fun viewOf(setup: Setup, origin: PaymentAttempt?, granted: Boolean, refund: Refund?): View =
        when (setup.status) {
            SetupStatus.CREATED -> View(
                SetupStage.CARD_AUTH_REQUIRED,
                SetupProgress.WAITING,
                listOf(BillingAction.CONTINUE_SETUP, BillingAction.CANCEL_SETUP),
            )

            SetupStatus.ISSUING -> polling(SetupStage.BILLING_KEY, SetupProgress.PROCESSING, FAST_POLL)

            SetupStatus.ISSUE_UNKNOWN -> restart(SetupStage.BILLING_KEY, SetupProgress.UNKNOWN)

            SetupStatus.ISSUE_REJECTED -> restart(SetupStage.BILLING_KEY, SetupProgress.DECLINED)

            SetupStatus.CANCELED -> restart(SetupStage.CLOSED, SetupProgress.CANCELED)

            SetupStatus.EXPIRED -> restart(SetupStage.CLOSED, SetupProgress.EXPIRED)

            SetupStatus.ISSUED -> when {
                setup.purpose == SetupPurpose.PURCHASE -> paymentView(origin, granted, refund)

                origin == null || origin.status == AttemptStatus.SUCCEEDED ->
                    View(SetupStage.COMPLETED, SetupProgress.COMPLETED, emptyList())

                origin.status == AttemptStatus.FAILED ->
                    View(SetupStage.PAYMENT, SetupProgress.DECLINED, listOf(BillingAction.CHANGE_CARD))

                else -> paymentView(origin, granted, refund)
            }
        }

    private fun paymentView(origin: PaymentAttempt?, granted: Boolean, refund: Refund?): View = when (origin?.status) {
        null, AttemptStatus.PENDING, AttemptStatus.PROCESSING ->
            polling(SetupStage.PAYMENT, SetupProgress.PROCESSING, FAST_POLL)

        AttemptStatus.UNKNOWN -> polling(SetupStage.PAYMENT, SetupProgress.UNKNOWN, SLOW_POLL)

        AttemptStatus.FAILED -> restart(SetupStage.PAYMENT, SetupProgress.DECLINED)

        AttemptStatus.SUCCEEDED -> when {
            refund != null -> refundView(refund)
            granted -> View(SetupStage.COMPLETED, SetupProgress.COMPLETED, emptyList())
            origin.requiresManualReview -> View(SetupStage.ACCESS, SetupProgress.ACTION_REQUIRED, emptyList())
            else -> polling(SetupStage.ACCESS, SetupProgress.PROCESSING, SLOW_POLL)
        }
    }

    private fun refundView(refund: Refund): View = when {
        refund.requiresManualReview -> View(SetupStage.ACCESS, SetupProgress.ACTION_REQUIRED, emptyList())
        refund.status == RefundStatus.SUCCEEDED -> restart(SetupStage.ACCESS, SetupProgress.CANCELED)
        refund.status == RefundStatus.UNKNOWN -> polling(SetupStage.ACCESS, SetupProgress.UNKNOWN, SLOW_POLL)
        else -> polling(SetupStage.ACCESS, SetupProgress.PROCESSING, SLOW_POLL)
    }

    private fun polling(stage: SetupStage, progress: SetupProgress, seconds: Int) =
        View(stage, progress, listOf(BillingAction.REFRESH_STATUS), seconds)

    private fun restart(stage: SetupStage, progress: SetupProgress) =
        View(stage, progress, listOf(BillingAction.START_PURCHASE))

    companion object {
        private const val FAST_POLL = 2
        private const val SLOW_POLL = 5

        private const val RECENT_ATTEMPTS = 20

        fun summaryOf(attempt: PaymentAttempt, refund: Refund?) = BillingAttemptSummary(
            attemptId = requireNotNull(attempt.id),
            cycleId = attempt.cycleId,
            attemptNumber = attempt.attemptNumber,
            status = attempt.status,
            errorCode = attempt.errorCode,
            requiresManualReview = attempt.requiresManualReview,
            refundStatus = refund?.status,
            refundOrigin = refund?.origin,
        )
    }
}

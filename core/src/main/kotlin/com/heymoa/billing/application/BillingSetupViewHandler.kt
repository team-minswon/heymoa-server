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

/**
 * 등록 하나를 원 등록자에게 보이는 상태로 옮긴다(12번 설계 4절 표). 등록 조회·완료·취소가 같은 모양을 돌려준다.
 * allowedActions 는 화면 분기용이고 명령의 권한·상태 검사를 대신하지 않는다.
 */
@Component
class BillingSetupViewHandler(
    private val attempts: PaymentAttemptRepository,
    private val cycles: CycleRepository,
    private val grants: EntitlementGrantRepository,
    private val contracts: ContractRepository,
    private val refunds: RefundRepository,
) {
    fun statusOf(setup: Setup, workspaceId: String, accessLost: Boolean): BillingSetupStatusResult {
        // 카드 교체는 미납 유예 중이면 열린 갱신 cycle 을 다시 청구한다(APP-1623). 승인되면 cycle 이 닫혀 시도가 안 잡히고 완료로 보인다
        val cycleId = setup.purchaseCycleId
            ?: cycles.findOpenBySubscriptionId(setup.subscriptionId)?.id?.takeIf {
                setup.purpose == SetupPurpose.REPLACE
            }
        val cycleAttempts = cycleId
            ?.takeIf { setup.status == SetupStatus.ISSUED }
            ?.let(attempts::findAllByCycleId)
            .orEmpty()
        // 이 등록이 만든 승인. 구매 cycle 의 시도는 하나이고, 미납 갱신 cycle 은 카드마다 하나다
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
            // contract 는 등록에 고정돼 바뀌지 않는다(PK 한 번 읽기)
            provider = contracts.findById(setup.contractId)?.scope?.provider,
            planCode = setup.plan.planCode,
            testPaymentNotice = setup.plan.testPaymentNotice,
            failureCode = setup.failureCode,
            originAttempt = origin?.let { summaryOf(it, originRefund) },
            latestAttempt = latest?.let { summaryOf(it, if (it.id == origin?.id) originRefund else null) },
            paidPeriod = grant?.let { BillingPeriod(it.startsAt, it.endsAt) },
        )
    }

    private data class View(
        val stage: SetupStage,
        val progress: SetupProgress,
        val actions: List<BillingAction>,
        val pollAfterSeconds: Int? = null,
    )

    private fun viewOf(setup: Setup, origin: PaymentAttempt?, granted: Boolean, refund: Refund?): View =
        when (setup.status) {
            // 카드 제출을 기다린다
            SetupStatus.CREATED -> View(
                SetupStage.CARD_AUTH_REQUIRED,
                SetupProgress.WAITING,
                listOf(BillingAction.CONTINUE_SETUP, BillingAction.CANCEL_SETUP),
            )

            // 다른 제출이 발급을 보내는 중이다(같은 등록의 중복 클릭)
            SetupStatus.ISSUING -> polling(SetupStage.BILLING_KEY, SetupProgress.PROCESSING, FAST_POLL)

            // 발급 응답을 잃었다. 다시 보내지 않으므로 새 등록부터 한다
            SetupStatus.ISSUE_UNKNOWN -> restart(SetupStage.BILLING_KEY, SetupProgress.UNKNOWN)

            SetupStatus.ISSUE_REJECTED -> restart(SetupStage.BILLING_KEY, SetupProgress.DECLINED)

            SetupStatus.CANCELED -> restart(SetupStage.CLOSED, SetupProgress.CANCELED)

            SetupStatus.EXPIRED -> restart(SetupStage.CLOSED, SetupProgress.EXPIRED)

            SetupStatus.ISSUED -> when {
                setup.purpose == SetupPurpose.PURCHASE -> paymentView(origin, granted, refund)

                origin == null || origin.status == AttemptStatus.SUCCEEDED ->
                    View(SetupStage.COMPLETED, SetupProgress.COMPLETED, emptyList())

                // 미납 유예 중 새 카드도 거절됐다. 유예가 남았으면 다른 카드로 다시 등록한다
                origin.status == AttemptStatus.FAILED ->
                    View(SetupStage.PAYMENT, SetupProgress.DECLINED, listOf(BillingAction.CHANGE_CARD))

                else -> paymentView(origin, granted, refund)
            }
        }

    private fun paymentView(origin: PaymentAttempt?, granted: Boolean, refund: Refund?): View = when (origin?.status) {
        // 발급 결과 반영이 첫 승인을 아직 안 만들었거나 청구 중단으로 건너뛰었다
        null, AttemptStatus.PENDING, AttemptStatus.PROCESSING ->
            polling(SetupStage.PAYMENT, SetupProgress.PROCESSING, FAST_POLL)

        AttemptStatus.UNKNOWN -> polling(SetupStage.PAYMENT, SetupProgress.UNKNOWN, SLOW_POLL)

        // 확정 거절은 그 회차의 끝이다(카드도 지운다). 다시 쓰려면 카드 등록부터 새로 시작한다
        AttemptStatus.FAILED -> restart(SetupStage.PAYMENT, SetupProgress.DECLINED)

        AttemptStatus.SUCCEEDED -> when {
            refund != null -> refundView(refund)
            granted -> View(SetupStage.COMPLETED, SetupProgress.COMPLETED, emptyList())
            origin.requiresManualReview -> View(SetupStage.ACCESS, SetupProgress.ACTION_REQUIRED, emptyList())
            else -> polling(SetupStage.ACCESS, SetupProgress.PROCESSING, SLOW_POLL)
        }
    }

    /**
     * 승인은 됐지만 권한 대신 취소가 걸렸다(보상 취소·환불). 진행 중은 ACCESS / PROCESSING·UNKNOWN, 취소 완료는 ACCESS / CANCELED(새 구매 가능),
     * 거절·격리는 ACCESS / ACTION_REQUIRED 다. 어느 쪽인지는 시도 요약의 refundStatus·refundOrigin 이 정확히 준다.
     */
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
        /** 12번 설계 4절: 처음 2초, 결과 불명은 5초. UI 정책이지 PG 제한 시간이 아니다. */
        private const val FAST_POLL = 2
        private const val SLOW_POLL = 5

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

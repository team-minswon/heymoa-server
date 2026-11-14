package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingAttemptSummary
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingProductView
import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.application.dto.WorkspaceBillingResult
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

/** 공간 요금제. [enforced] 는 결제 화면을 보여 주는가(집행 대상이거나 구매를 시작한 적이 있다)이고, false 면 [workspaceId] 만 채워진다. [detail] 은 ADMIN 에게만 있다. */
data class WorkspaceBillingResponse(
    val workspaceId: String,
    val enforced: Boolean,
    val status: SubscriptionStatus?,
    val closedReason: SubscriptionClosedReason?,
    val product: BillingProductResponse?,
    val currentPeriod: BillingPeriodResponse?,
    val cancelAtPeriodEnd: Boolean,
    /** 미납 유예의 끝(APP-1623). [status] 가 PAST_DUE 일 때만 있다. */
    val pastDueEndsAt: Instant?,
    val entitlement: BillingEntitlementResponse?,
    val mySetupId: String?,
    val teamSetupInProgress: Boolean,
    val latestAttemptStatus: AttemptStatus?,
    val allowedActions: List<BillingAction>,
    val detail: BillingAdminDetailResponse?,
) {
    companion object {
        fun from(result: WorkspaceBillingResult) = WorkspaceBillingResponse(
            workspaceId = result.workspaceId,
            enforced = result.enforced,
            status = result.status,
            closedReason = result.closedReason,
            product = result.product?.let(BillingProductResponse::from),
            currentPeriod = result.currentPeriod?.let(BillingPeriodResponse::from),
            cancelAtPeriodEnd = result.cancelAtPeriodEnd,
            pastDueEndsAt = result.pastDueEndsAt,
            entitlement = result.entitlement?.let(BillingEntitlementResponse::from),
            mySetupId = result.mySetupId,
            teamSetupInProgress = result.teamSetupInProgress,
            latestAttemptStatus = result.latestAttemptStatus,
            allowedActions = result.allowedActions,
            detail = result.detail?.let(BillingAdminDetailResponse::from),
        )
    }
}

data class BillingProductResponse(
    val planCode: String,
    val policyVersion: String,
    val amountKrw: Long,
    val currency: String,
    /** 결제 주기. 지금 상품은 월 구독 하나다. */
    val billingInterval: String,
    /** 기간당 녹음 제공량(분). null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    /** Free 의 달력월 녹음 제공량(분). 비교표용. */
    val freeRecordingAllowanceMinutes: Long,
    val agreementVersion: String,
    val testPaymentNotice: TestPaymentNotice?,
) {
    companion object {
        const val MONTH = "MONTH"

        fun from(view: BillingProductView) = BillingProductResponse(
            planCode = view.planCode,
            policyVersion = view.policyVersion,
            amountKrw = view.amountKrw,
            currency = view.currency,
            billingInterval = MONTH,
            recordingAllowanceMinutes = view.recordingAllowanceMinutes,
            freeRecordingAllowanceMinutes = view.freeRecordingAllowanceMinutes,
            agreementVersion = view.agreementVersion,
            testPaymentNotice = view.testPaymentNotice,
        )
    }
}

/** `[start, end)` — 끝 시각은 다음 기간의 시작이다. */
data class BillingPeriodResponse(val start: Instant, val end: Instant) {
    companion object {
        fun from(period: BillingPeriod) = BillingPeriodResponse(period.start, period.end)
    }
}

data class BillingEntitlementResponse(
    val kind: GrantSourceKind,
    /** 지금 플랜의 상품 코드(FREE|PRO). */
    val planCode: String,
    /** null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    val period: BillingPeriodResponse?,
) {
    companion object {
        fun from(view: BillingEntitlementView) = BillingEntitlementResponse(
            view.kind,
            view.planCode,
            view.recordingAllowanceMinutes,
            view.period?.let(BillingPeriodResponse::from),
        )
    }
}

data class BillingAttemptSummaryResponse(
    val attemptId: String,
    val cycleId: String,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val errorCode: String?,
    val requiresManualReview: Boolean,
    val refundStatus: RefundStatus?,
    val refundOrigin: RefundOrigin?,
) {
    companion object {
        fun from(summary: BillingAttemptSummary) = BillingAttemptSummaryResponse(
            attemptId = summary.attemptId,
            cycleId = summary.cycleId,
            attemptNumber = summary.attemptNumber,
            status = summary.status,
            errorCode = summary.errorCode,
            requiresManualReview = summary.requiresManualReview,
            refundStatus = summary.refundStatus,
            refundOrigin = summary.refundOrigin,
        )
    }
}

/** ADMIN 전용. 해지·재개 요청의 `expectedVersion` 이 여기서 나온다. */
data class BillingAdminDetailResponse(
    val subscriptionVersion: Long,
    val openCycleId: String?,
    val latestAttempt: BillingAttemptSummaryResponse?,
    val refundedAttempt: BillingAttemptSummaryResponse?,
    val methodVersion: Long?,
    val maskedCard: MaskedCardResponse?,
    val methodPayerIsMe: Boolean,
    val currentPaymentId: String?,
    val methodId: String?,
    /** 다음 갱신이 실제로 청구할 금액(원). 동의한 금액이라 `product.amountKrw` 와 다를 수 있다. 다음 결제가 없으면 null. */
    val nextChargeAmountKrw: Long?,
) {
    companion object {
        fun from(detail: BillingAdminDetail) = BillingAdminDetailResponse(
            subscriptionVersion = detail.subscriptionVersion,
            openCycleId = detail.openCycleId,
            latestAttempt = detail.latestAttempt?.let(BillingAttemptSummaryResponse::from),
            refundedAttempt = detail.refundedAttempt?.let(BillingAttemptSummaryResponse::from),
            methodVersion = detail.methodVersion,
            maskedCard = detail.maskedCard?.let(MaskedCardResponse::from),
            methodPayerIsMe = detail.methodPayerIsMe,
            currentPaymentId = detail.currentPaymentId,
            methodId = detail.methodId,
            nextChargeAmountKrw = detail.nextChargeAmountKrw,
        )
    }
}

/** PG 가 이미 마스킹해 준 카드 표시값. */
data class MaskedCardResponse(val issuer: String?, val number: String?, val cardType: String?) {
    companion object {
        fun from(card: MaskedCard) = MaskedCardResponse(card.issuer, card.number, card.cardType)
    }
}

/** 카드 등록을 연 결과. 다음은 카드 제출(`POST …/setups/{setupId}/card`)이다. */
data class BillingSetupCreatedResponse(
    val setupId: String,
    val purpose: SetupPurpose,
    val status: SetupStatus,
    val planCode: String,
    val amountKrw: Long,
    val currency: String,
    /** null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    val agreementVersion: String,
    val provider: BillingProvider,
    val testPaymentNotice: TestPaymentNotice?,
    val expiresAt: Instant,
    val statusUrl: String,
) {
    companion object {
        fun from(result: BillingSetupCreated) = BillingSetupCreatedResponse(
            setupId = result.setupId,
            purpose = result.purpose,
            status = result.status,
            planCode = result.planCode,
            amountKrw = result.amountKrw,
            currency = result.currency,
            recordingAllowanceMinutes = result.recordingAllowanceMinutes,
            agreementVersion = result.agreementVersion,
            provider = result.provider,
            testPaymentNotice = result.testPaymentNotice,
            expiresAt = result.expiresAt,
            statusUrl = statusUrlOf(result.setupId),
        )
    }
}

/** 원 등록자에게 보이는 등록 상태. 권한을 잃었으면(`stage=ACCESS_LOST`) 공간·금액·시도·기간이 비고 상태만 있다. */
data class BillingSetupStatusResponse(
    val setupId: String,
    val workspaceId: String?,
    val purpose: SetupPurpose,
    val setupStatus: SetupStatus,
    val stage: SetupStage,
    val status: SetupProgress,
    val allowedActions: List<BillingAction>,
    val pollAfterSeconds: Int?,
    val amountKrw: Long?,
    /** 등록에 고정된 PG. 권한을 잃었으면 null. */
    val provider: BillingProvider?,
    /** 등록에 고정된 상품 코드(PRO). 권한을 잃었으면 null. */
    val planCode: String?,
    val testPaymentNotice: TestPaymentNotice?,
    val failureCode: String?,
    val originAttempt: BillingAttemptSummaryResponse?,
    val latestAttempt: BillingAttemptSummaryResponse?,
    val paidPeriod: BillingPeriodResponse?,
    val statusUrl: String,
) {
    companion object {
        fun from(result: BillingSetupStatusResult) = BillingSetupStatusResponse(
            setupId = result.setupId,
            workspaceId = result.workspaceId,
            purpose = result.purpose,
            setupStatus = result.setupStatus,
            stage = result.stage,
            status = result.status,
            allowedActions = result.allowedActions,
            pollAfterSeconds = result.pollAfterSeconds,
            amountKrw = result.amountKrw,
            provider = result.provider,
            planCode = result.planCode,
            testPaymentNotice = result.testPaymentNotice,
            failureCode = result.failureCode,
            originAttempt = result.originAttempt?.let(BillingAttemptSummaryResponse::from),
            latestAttempt = result.latestAttempt?.let(BillingAttemptSummaryResponse::from),
            paidPeriod = result.paidPeriod?.let(BillingPeriodResponse::from),
            statusUrl = statusUrlOf(result.setupId),
        )
    }
}

/** 등록 상태를 다시 읽는 곳. 명령이 끝나도 실행은 tick 이 하므로 화면은 여기를 polling 한다. */
private fun statusUrlOf(setupId: String) = "/v1/me/billing/setups/$setupId"

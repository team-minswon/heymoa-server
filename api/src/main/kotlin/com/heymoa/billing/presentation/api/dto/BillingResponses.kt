package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.RegistrationStart
import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingAttemptSummary
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingPaymentRetried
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
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

/** 공간 요금제. 집행 대상이 아니면 [enforced]=false 와 [workspaceId] 만 채워진다. [detail] 은 ADMIN 에게만 있다. */
data class WorkspaceBillingResponse(
    val workspaceId: String,
    val enforced: Boolean,
    val status: SubscriptionStatus?,
    val product: BillingProductResponse?,
    val currentPeriod: BillingPeriodResponse?,
    val cancelAtPeriodEnd: Boolean,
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
            product = result.product?.let(BillingProductResponse::from),
            currentPeriod = result.currentPeriod?.let(BillingPeriodResponse::from),
            cancelAtPeriodEnd = result.cancelAtPeriodEnd,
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

/** ADMIN 전용. 재결제 요청의 `expectedVersion`·`methodVersion`·`expectedFailedAttemptId` 가 여기서 나온다. */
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
        )
    }
}

/** PG 가 이미 마스킹해 준 카드 표시값. */
data class MaskedCardResponse(val issuer: String?, val number: String?, val cardType: String?) {
    companion object {
        fun from(card: MaskedCard) = MaskedCardResponse(card.issuer, card.number, card.cardType)
    }
}

/**
 * 카드 등록을 연 결과. [registration] 은 이번 요청이 새로 연 등록일 때만 있다 — state 원문이 실려 한 번만 나간다.
 * 같은 requestKey 재전송이나 본인 진행 중 등록을 돌려줄 때는 null 이고, 이어 가려면 취소한 뒤 새로 연다.
 */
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
    val registration: BillingRegistrationResponse?,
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
            registration = result.registration?.let(BillingRegistrationResponse::from),
            statusUrl = statusUrlOf(result.setupId),
        )
    }
}

/** 브라우저가 카드 등록으로 가는 값. [redirectUrl] 은 서버가 조립했고 [parameters] 는 PG SDK 가 받는 공개 값이다(비밀값 없음). */
data class BillingRegistrationResponse(val redirectUrl: String?, val parameters: Map<String, String>) {
    companion object {
        fun from(start: RegistrationStart) = BillingRegistrationResponse(start.redirectUrl, start.parameters)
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

data class BillingPaymentRetriedResponse(
    val attemptId: String,
    val cycleId: String,
    val attemptNumber: Int,
    val status: AttemptStatus,
) {
    companion object {
        fun from(result: BillingPaymentRetried) =
            BillingPaymentRetriedResponse(result.attemptId, result.cycleId, result.attemptNumber, result.status)
    }
}

/** 등록 상태를 다시 읽는 곳. 명령이 끝나도 실행은 tick 이 하므로 화면은 여기를 polling 한다. */
private fun statusUrlOf(setupId: String) = "/v1/me/billing/setups/$setupId"

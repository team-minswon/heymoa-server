package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import java.time.Instant

/**
 * 공간 요금제 조회. 집행 대상이 아니면 [enforced]=false 와 공간 id 만 있다. 청구 상세([detail])는 ADMIN 에게만 있다.
 * root 가 없으면 FREE 로 답하고 조회가 root 를 만들지 않는다.
 */
data class WorkspaceBillingResult(
    val workspaceId: String,
    val enforced: Boolean,
    val status: SubscriptionStatus? = null,
    val product: BillingProductView? = null,
    val currentPeriod: BillingPeriod? = null,
    val cancelAtPeriodEnd: Boolean = false,
    val entitlement: BillingEntitlementView? = null,
    /** 내가 연 진행 중 등록. 남의 것이면 null 이고 [teamSetupInProgress] 만 true 다. */
    val mySetupId: String? = null,
    val teamSetupInProgress: Boolean = false,
    /** OPEN cycle 의 최신 시도 상태. */
    val latestAttemptStatus: AttemptStatus? = null,
    val allowedActions: List<BillingAction> = emptyList(),
    val detail: BillingAdminDetail? = null,
)

data class BillingProductView(
    val planCode: String,
    val policyVersion: String,
    val amountKrw: Long,
    val currency: String,
    /** 유료 상품의 기간당 녹음 제공량(분). null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    /** Free 의 달력월 녹음 제공량(분). 비교표용. */
    val freeRecordingAllowanceMinutes: Long,
    val agreementVersion: String,
    val testPaymentNotice: TestPaymentNotice?,
)

/** 지금 유효한 녹음 권한. 유료 지급이 없으면 Free 제공량이다. [planCode] 는 지금 플랜의 상품 코드(FREE|PRO)다. */
data class BillingEntitlementView(
    val kind: GrantSourceKind,
    val planCode: String,
    /** null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    val period: BillingPeriod?,
)

/** ADMIN 전용. 재결제 명령이 보낼 [subscriptionVersion]·[methodVersion]·실패 시도 id 가 여기서 나온다. */
data class BillingAdminDetail(
    val subscriptionVersion: Long,
    val openCycleId: String?,
    val latestAttempt: BillingAttemptSummary?,
    /** root 의 가장 최근 환불이 걸린 승인(환불 상태·출처 포함). 보상 취소로 열린 cycle 이 없어도 진행·완료를 보인다. 없으면 null. */
    val refundedAttempt: BillingAttemptSummary? = null,
    val methodVersion: Long?,
    val maskedCard: MaskedCard?,
    val methodPayerIsMe: Boolean,
    /** 지금 유료 기간의 승인(환불 요청의 paymentId). 없으면 null. */
    val currentPaymentId: String? = null,
    /** ACTIVE 결제 수단(수단 삭제의 methodId). 없으면 null. */
    val methodId: String? = null,
)

data class RetryBillingPaymentCommand(
    val workspaceId: String,
    val userId: String,
    val cycleId: String,
    val requestKey: String,
    val expectedFailedAttemptId: String,
    val expectedVersion: Long,
    val methodVersion: Long,
)

data class BillingPaymentRetried(
    val attemptId: String,
    val cycleId: String,
    val attemptNumber: Int,
    val status: AttemptStatus,
)

/** 해지 예약·재개 명령. [expectedVersion] 은 화면이 본 root version 이다(`detail.subscriptionVersion`). */
data class ChangeBillingSubscriptionCommand(
    val workspaceId: String,
    val userId: String,
    val requestKey: String,
    val expectedVersion: Long,
)

/** 해지 예약·재개 뒤 root 의 지금 상태. 같은 requestKey 재전송도 지금 상태를 돌려준다(옛 결과를 다시 적용하지 않는다). */
data class BillingSubscriptionState(
    val subscriptionId: String,
    val status: SubscriptionStatus,
    val cancelAtPeriodEnd: Boolean,
    val currentPeriod: BillingPeriod?,
    val version: Long,
)

/**
 * 사용자 전액 환불 명령. 화면이 본 승인([paymentAttemptId])·금액·root version 을 고정한다 — 최신 청구가 바뀌었거나 금액이 다르면
 * 409 `BILLING_STATE_CHANGED` 다. 금액은 검증용이고 환불 금액은 원 승인 금액이다(부분 환불 없음).
 */
data class RequestBillingRefundCommand(
    val workspaceId: String,
    val userId: String,
    val requestKey: String,
    val paymentAttemptId: String,
    val amountKrw: Long,
    val expectedVersion: Long,
)

data class BillingRefundRequested(
    val refundId: String,
    val paymentAttemptId: String,
    val amountKrw: Long,
    val origin: RefundOrigin,
    val status: RefundStatus,
)

data class DeleteBillingPaymentMethodCommand(val workspaceId: String, val userId: String, val methodId: String)

/** 결제 한 건(승인 시도)의 상세. 공간 ADMIN 이 보고, 내 결제 내역은 같은 모양을 공간 정보와 함께 쓴다. */
data class BillingPaymentDetail(
    val paymentId: String,
    val workspaceId: String,
    /** 결제 때의 공간 이름. 공간이 지워져도 남는다. */
    val workspaceName: String,
    val cycleId: String,
    val kind: CycleKind,
    val cycleStatus: CycleStatus,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val amountKrw: Long,
    val currency: String,
    /** 확정한 기간(첫 구매 OPEN 동안은 null)이나 갱신 예정 기간. */
    val period: BillingPeriod?,
    val completedAt: Instant?,
    val errorCode: String?,
    val maskedCard: MaskedCard?,
    val payerIsMe: Boolean,
    val refundStatus: RefundStatus?,
    val refundOrigin: RefundOrigin?,
)

package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.dto.BillingPaymentDetail
import com.heymoa.billing.application.dto.BillingRefundRequested
import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.WorkspaceBillingPayment
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant

/** 해지 예약·재개. [expectedVersion] 은 화면이 본 `detail.subscriptionVersion` 이다. */
data class ChangeBillingSubscriptionRequest(
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
    @field:Min(0) val expectedVersion: Long,
)

/** 운영자 전액 환불. [reason] 은 문의 내용을 요약한 자유 글(필수)이고 PG 로 보내지 않는다. */
data class RequestOperatorRefundRequest(
    @field:NotBlank @field:Size(max = Refund.MAX_REASON_NOTE_LENGTH) val reason: String,
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
)

data class BillingSubscriptionStateResponse(
    val subscriptionId: String,
    val status: SubscriptionStatus,
    val cancelAtPeriodEnd: Boolean,
    val currentPeriod: BillingPeriodResponse?,
    val subscriptionVersion: Long,
) {
    companion object {
        fun from(state: BillingSubscriptionState) = BillingSubscriptionStateResponse(
            subscriptionId = state.subscriptionId,
            status = state.status,
            cancelAtPeriodEnd = state.cancelAtPeriodEnd,
            currentPeriod = state.currentPeriod?.let(BillingPeriodResponse::from),
            subscriptionVersion = state.version,
        )
    }
}

data class BillingRefundResponse(
    val refundId: String,
    val paymentId: String,
    val amountKrw: Long,
    val origin: RefundOrigin,
    val status: RefundStatus,
) {
    companion object {
        fun from(result: BillingRefundRequested) = BillingRefundResponse(
            result.refundId,
            result.paymentAttemptId,
            result.amountKrw,
            result.origin,
            result.status,
        )
    }
}

data class BillingPaymentResponse(
    val paymentId: String,
    val workspaceId: String,
    val workspaceName: String,
    val cycleId: String,
    val kind: CycleKind,
    val cycleStatus: CycleStatus,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val amountKrw: Long,
    val currency: String,
    val period: BillingPeriodResponse?,
    val completedAt: Instant?,
    val errorCode: String?,
    val maskedCard: MaskedCardResponse?,
    val payerIsMe: Boolean,
    val refundStatus: RefundStatus?,
    val refundOrigin: RefundOrigin?,
    /** PG 의 매출전표 주소(https). 없으면 null. */
    val receiptUrl: String?,
) {
    companion object {
        fun from(detail: BillingPaymentDetail) = BillingPaymentResponse(
            paymentId = detail.paymentId,
            workspaceId = detail.workspaceId,
            workspaceName = detail.workspaceName,
            cycleId = detail.cycleId,
            kind = detail.kind,
            cycleStatus = detail.cycleStatus,
            attemptNumber = detail.attemptNumber,
            status = detail.status,
            amountKrw = detail.amountKrw,
            currency = detail.currency,
            period = detail.period?.let(BillingPeriodResponse::from),
            completedAt = detail.completedAt,
            errorCode = detail.errorCode,
            maskedCard = detail.maskedCard?.let(MaskedCardResponse::from),
            payerIsMe = detail.payerIsMe,
            refundStatus = detail.refundStatus,
            refundOrigin = detail.refundOrigin,
            receiptUrl = detail.receiptUrl,
        )
    }
}

data class MyBillingPaymentsResponse(val payments: List<BillingPaymentResponse>)

/** 공간 결제 내역의 한 줄. 내 결제 내역의 항목에서 카드 표시값을 빼고 결제자 이름을 더했다. */
data class WorkspaceBillingPaymentResponse(
    val paymentId: String,
    val workspaceId: String,
    val workspaceName: String,
    val cycleId: String,
    val kind: CycleKind,
    val cycleStatus: CycleStatus,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val amountKrw: Long,
    val currency: String,
    val period: BillingPeriodResponse?,
    val completedAt: Instant?,
    val errorCode: String?,
    val payerIsMe: Boolean,
    /** 그 결제에 쓴 수단을 등록한 사용자의 이름. 탈퇴해 알 수 없으면 null. */
    val payerName: String?,
    val refundStatus: RefundStatus?,
    val refundOrigin: RefundOrigin?,
    /** PG 의 매출전표 주소(https). 없으면 null. */
    val receiptUrl: String?,
) {
    companion object {
        fun from(item: WorkspaceBillingPayment) = with(BillingPaymentResponse.from(item.payment)) {
            WorkspaceBillingPaymentResponse(
                paymentId = paymentId,
                workspaceId = workspaceId,
                workspaceName = workspaceName,
                cycleId = cycleId,
                kind = kind,
                cycleStatus = cycleStatus,
                attemptNumber = attemptNumber,
                status = status,
                amountKrw = amountKrw,
                currency = currency,
                period = period,
                completedAt = completedAt,
                errorCode = errorCode,
                payerIsMe = payerIsMe,
                payerName = item.payerName,
                refundStatus = refundStatus,
                refundOrigin = refundOrigin,
                receiptUrl = receiptUrl,
            )
        }
    }
}

data class WorkspaceBillingPaymentsResponse(val payments: List<WorkspaceBillingPaymentResponse>)

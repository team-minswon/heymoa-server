package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.application.BillingReview
import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Duration
import java.time.Instant

/** 승인 시도 확정(APP-1576). APPROVED 면 [pgTransactionKey](PG 결제 키)가 있어야 한다. web 이 부르지 않아 계약에 없다. */
data class ResolveChargeAttemptRequest(
    val outcome: ChargeResolution,
    @field:Size(max = MAX_PG_KEY_LENGTH) val pgTransactionKey: String? = null,
    @field:NotBlank @field:Size(max = BillingOperatorAction.MAX_REASON_LENGTH) val reason: String,
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
) {
    @get:AssertTrue(message = "승인 확정에는 pgTransactionKey 가 필요합니다")
    val pgTransactionKeyGiven: Boolean get() = outcome != ChargeResolution.APPROVED || !pgTransactionKey.isNullOrBlank()
}

/** 환불 확정(APP-1576). COMPLETED 면 [pgTransactionKey](PG 취소 거래 키)가 있어야 한다. */
data class ResolveRefundRequest(
    val outcome: RefundResolution,
    @field:Size(max = MAX_PG_KEY_LENGTH) val pgTransactionKey: String? = null,
    @field:NotBlank @field:Size(max = BillingOperatorAction.MAX_REASON_LENGTH) val reason: String,
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
) {
    @get:AssertTrue(message = "취소 확정에는 pgTransactionKey 가 필요합니다")
    val pgTransactionKeyGiven: Boolean get() = outcome != RefundResolution.COMPLETED ||
        !pgTransactionKey.isNullOrBlank()
}

data class AcknowledgeBillingReviewRequest(
    @field:NotBlank @field:Size(max = BillingOperatorAction.MAX_REASON_LENGTH) val reason: String,
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
)

/** 운영 명령 한 건의 감사 기록. 같은 requestKey 재전송은 같은 응답이다. */
data class BillingOperatorActionResponse(
    val actionId: String,
    val action: BillingOperatorActionKind,
    val targetKind: BillingReviewKind,
    val targetId: String,
    val workspaceId: String?,
    val createdAt: Instant,
) {
    companion object {
        fun from(action: BillingOperatorAction) = BillingOperatorActionResponse(
            requireNotNull(action.id),
            action.action,
            action.targetKind,
            action.targetId,
            action.workspaceId,
            requireNotNull(action.createdAt),
        )
    }
}

/** 사람이 봐야 하는 항목 한 줄. 빌링키·카드·이메일은 없다. */
data class BillingReviewResponse(
    val kind: BillingReviewKind,
    val id: String,
    val workspaceId: String?,
    val subscriptionId: String?,
    val orderId: String?,
    val amountKrw: Long?,
    val status: String,
    val reason: String?,
    val createdAt: Instant,
    val ageSeconds: Long,
) {
    companion object {
        fun from(review: BillingReview, now: Instant) = BillingReviewResponse(
            review.kind,
            review.id,
            review.workspaceId,
            review.subscriptionId,
            review.orderId,
            review.amountKrw,
            review.status,
            review.reason,
            review.createdAt,
            Duration.between(review.createdAt, now).seconds,
        )
    }
}

data class BillingReviewListResponse(val reviews: List<BillingReviewResponse>)

/** PG 결제·취소 키의 입력 상한(200자). DB 열은 PG 별 길이를 복사하지 않는다. */
private const val MAX_PG_KEY_LENGTH = 200

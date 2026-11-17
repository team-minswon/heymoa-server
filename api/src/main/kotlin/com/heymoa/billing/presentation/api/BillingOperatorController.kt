package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.AcknowledgeBillingReviewService
import com.heymoa.billing.application.GetBillingReviewsService
import com.heymoa.billing.application.RequestOperatorRefundService
import com.heymoa.billing.application.ResolveChargeAttemptService
import com.heymoa.billing.application.ResolveRefundService
import com.heymoa.billing.application.dto.AcknowledgeBillingReviewCommand
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.dto.ResolveRefundCommand
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.presentation.api.dto.AcknowledgeBillingReviewRequest
import com.heymoa.billing.presentation.api.dto.BillingOperatorActionResponse
import com.heymoa.billing.presentation.api.dto.BillingRefundResponse
import com.heymoa.billing.presentation.api.dto.BillingReviewListResponse
import com.heymoa.billing.presentation.api.dto.BillingReviewResponse
import com.heymoa.billing.presentation.api.dto.RequestOperatorRefundRequest
import com.heymoa.billing.presentation.api.dto.ResolveChargeAttemptRequest
import com.heymoa.billing.presentation.api.dto.ResolveRefundRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

@RestController
class BillingOperatorController(
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val getBillingReviewsService: GetBillingReviewsService,
    private val resolveChargeAttemptService: ResolveChargeAttemptService,
    private val resolveRefundService: ResolveRefundService,
    private val acknowledgeBillingReviewService: AcknowledgeBillingReviewService,
    private val clock: Clock,
) {
    @PostMapping("/v1/billing/operator/payments/{paymentId}/refunds")
    fun requestOperatorRefund(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable paymentId: String,
        @Valid @RequestBody request: RequestOperatorRefundRequest,
    ): ResponseEntity<AppResponse<BillingRefundResponse>> {
        val command = RequestOperatorRefundCommand(principal.userId, paymentId, request.reason, request.requestKey)
        val result = requestOperatorRefundService(command)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(BillingRefundResponse.from(result)))
    }

    @GetMapping("/v1/billing/operator/reviews")
    fun getReviews(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<BillingReviewListResponse>> {
        val now = clock.instant()
        val response =
            BillingReviewListResponse(
                getBillingReviewsService(principal.userId).map {
                    BillingReviewResponse.from(it, now)
                },
            )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PostMapping("/v1/billing/operator/attempts/{attemptId}/resolution")
    fun resolveAttempt(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable attemptId: String,
        @Valid @RequestBody request: ResolveChargeAttemptRequest,
    ): ResponseEntity<AppResponse<BillingOperatorActionResponse>> {
        val command = ResolveChargeAttemptCommand(
            principal.userId,
            attemptId,
            request.outcome,
            request.pgTransactionKey?.takeIf { it.isNotBlank() },
            request.reason,
            request.requestKey,
        )
        return ResponseEntity.ok(
            AppResponse.success(BillingOperatorActionResponse.from(resolveChargeAttemptService(command))),
        )
    }

    @PostMapping("/v1/billing/operator/refunds/{refundId}/resolution")
    fun resolveRefund(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable refundId: String,
        @Valid @RequestBody request: ResolveRefundRequest,
    ): ResponseEntity<AppResponse<BillingOperatorActionResponse>> {
        val command = ResolveRefundCommand(
            principal.userId,
            refundId,
            request.outcome,
            request.pgTransactionKey?.takeIf { it.isNotBlank() },
            request.reason,
            request.requestKey,
        )
        return ResponseEntity.ok(AppResponse.success(BillingOperatorActionResponse.from(resolveRefundService(command))))
    }

    @PostMapping("/v1/billing/operator/reviews/{kind}/{id}/acknowledgement")
    fun acknowledge(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable kind: BillingReviewKind,
        @PathVariable id: String,
        @Valid @RequestBody request: AcknowledgeBillingReviewRequest,
    ): ResponseEntity<AppResponse<BillingOperatorActionResponse>> {
        val command = AcknowledgeBillingReviewCommand(principal.userId, kind, id, request.reason, request.requestKey)
        return ResponseEntity.ok(
            AppResponse.success(BillingOperatorActionResponse.from(acknowledgeBillingReviewService(command))),
        )
    }
}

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
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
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
import com.heymoa.shared.infra.BillingProperties
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

/**
 * 운영자 입구(2026-11-11 결정 「환불은 문의로만」). 로그인 사용자 중 `billing.operator-user-ids` 에 든 사람만 부르고, 아니면 404 다.
 * **DocsTest 를 두지 않는다** — web 이 부르지 않는 경로라 계약(OpenAPI)·web 생성 훅에 들어가지 않게 한다. 동작은 `BillingOperatorControllerApiTest` 가 본다.
 */
@RestController
class BillingOperatorController(
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val getBillingReviewsService: GetBillingReviewsService,
    private val resolveChargeAttemptService: ResolveChargeAttemptService,
    private val resolveRefundService: ResolveRefundService,
    private val acknowledgeBillingReviewService: AcknowledgeBillingReviewService,
    private val properties: BillingProperties,
    private val clock: Clock,
) {
    /**
     * 운영자 여부를 **본문을 읽기 전에** 가른다. `@ModelAttribute` 메서드는 핸들러 인자(본문 변환·`@Valid`)보다 먼저 돌아서, 운영자가 아니면 본문이
     * 비었거나 깨졌어도 400 이 아니라 404 다(입구를 드러내지 않는다). 서비스의 같은 검사는 그대로 둔다.
     */
    @ModelAttribute
    fun rejectNonOperator(@AuthenticationPrincipal principal: UserPrincipal) {
        if (!properties.isOperator(principal.userId)) throw BillingPaymentNotFoundException()
    }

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

    /** 사람이 봐야 하는 결제 항목 다섯 종류(APP-1576). 감시의 수동 확인 대기와 같은 조건이다. */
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

    /** 「확인함」 — 회복 불가 등록(SETUP)·격리 거래(REMOTE_TRANSACTION)·키 삭제 수동 확인(KEY_DELETION). 상태는 바꾸지 않는다. */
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

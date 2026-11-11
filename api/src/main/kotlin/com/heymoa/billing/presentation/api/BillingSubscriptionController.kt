package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.CancelBillingSubscriptionService
import com.heymoa.billing.application.DeleteBillingPaymentMethodService
import com.heymoa.billing.application.GetBillingPaymentService
import com.heymoa.billing.application.GetMyBillingPaymentsService
import com.heymoa.billing.application.RequestBillingRefundService
import com.heymoa.billing.application.ResumeBillingSubscriptionService
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.DeleteBillingPaymentMethodCommand
import com.heymoa.billing.application.dto.RequestBillingRefundCommand
import com.heymoa.billing.presentation.api.dto.BillingPaymentResponse
import com.heymoa.billing.presentation.api.dto.BillingRefundResponse
import com.heymoa.billing.presentation.api.dto.BillingSubscriptionStateResponse
import com.heymoa.billing.presentation.api.dto.ChangeBillingSubscriptionRequest
import com.heymoa.billing.presentation.api.dto.MyBillingPaymentsResponse
import com.heymoa.billing.presentation.api.dto.RequestBillingRefundRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 구매 이후의 구독 관리(APP-1559, 12번 설계 「구매 이후의 명령」). 해지 예약·재개·카드 삭제·환불 요청은 PG 를 부르지 않는다 — 환불 취소와
 * 빌링키 삭제는 서버 tick 이 한다. 카드 변경은 기존 등록 API(`POST …/billing/setups`, `purpose=REPLACE`)를 쓴다.
 */
@RestController
class BillingSubscriptionController(
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
    private val requestBillingRefundService: RequestBillingRefundService,
    private val getBillingPaymentService: GetBillingPaymentService,
    private val getMyBillingPaymentsService: GetMyBillingPaymentsService,
    private val deleteBillingPaymentMethodService: DeleteBillingPaymentMethodService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/billing/subscription/cancel")
    fun cancelBillingSubscription(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: ChangeBillingSubscriptionRequest,
    ): ResponseEntity<AppResponse<BillingSubscriptionStateResponse>> {
        val command =
            ChangeBillingSubscriptionCommand(workspaceId, principal.userId, request.requestKey, request.expectedVersion)
        val result = cancelBillingSubscriptionService(command)
        return ResponseEntity.ok(AppResponse.success(BillingSubscriptionStateResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/subscription/resume")
    fun resumeBillingSubscription(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: ChangeBillingSubscriptionRequest,
    ): ResponseEntity<AppResponse<BillingSubscriptionStateResponse>> {
        val command =
            ChangeBillingSubscriptionCommand(workspaceId, principal.userId, request.requestKey, request.expectedVersion)
        val result = resumeBillingSubscriptionService(command)
        return ResponseEntity.ok(AppResponse.success(BillingSubscriptionStateResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/payments/{paymentId}/refunds")
    fun requestBillingRefund(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable paymentId: String,
        @Valid @RequestBody request: RequestBillingRefundRequest,
    ): ResponseEntity<AppResponse<BillingRefundResponse>> {
        val command = RequestBillingRefundCommand(
            workspaceId = workspaceId,
            userId = principal.userId,
            requestKey = request.requestKey,
            paymentAttemptId = paymentId,
            amountKrw = request.amountKrw,
            expectedVersion = request.expectedVersion,
        )
        val result = requestBillingRefundService(command)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(BillingRefundResponse.from(result)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/billing/payments/{paymentId}")
    fun getBillingPayment(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable paymentId: String,
    ): ResponseEntity<AppResponse<BillingPaymentResponse>> {
        val result = getBillingPaymentService(workspaceId, principal.userId, paymentId)
        return ResponseEntity.ok(AppResponse.success(BillingPaymentResponse.from(result)))
    }

    @GetMapping("/v1/me/billing/payments")
    fun getMyBillingPayments(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<MyBillingPaymentsResponse>> {
        val response =
            MyBillingPaymentsResponse(getMyBillingPaymentsService(principal.userId).map(BillingPaymentResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/billing/payment-methods/{methodId}")
    fun deleteBillingPaymentMethod(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable methodId: String,
    ): ResponseEntity<Void> {
        deleteBillingPaymentMethodService(DeleteBillingPaymentMethodCommand(workspaceId, principal.userId, methodId))
        return ResponseEntity.noContent().build()
    }
}

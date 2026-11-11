package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.RequestOperatorRefundService
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.presentation.api.dto.BillingRefundResponse
import com.heymoa.billing.presentation.api.dto.RequestOperatorRefundRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.shared.infra.BillingProperties
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 운영자 입구(2026-11-11 결정 「환불은 문의로만」). 로그인 사용자 중 `billing.operator-user-ids` 에 든 사람만 부르고, 아니면 404 다.
 * **DocsTest 를 두지 않는다** — web 이 부르지 않는 경로라 계약(OpenAPI)·web 생성 훅에 들어가지 않게 한다. 동작은 `BillingOperatorControllerApiTest` 가 본다.
 */
@RestController
class BillingOperatorController(
    private val requestOperatorRefundService: RequestOperatorRefundService,
    private val properties: BillingProperties,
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
}

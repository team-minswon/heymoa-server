package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.CancelBillingSetupService
import com.heymoa.billing.application.CompleteBillingSetupService
import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.GetMyBillingSetupService
import com.heymoa.billing.application.GetWorkspaceBillingService
import com.heymoa.billing.application.RetryBillingPaymentService
import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.dto.RetryBillingPaymentCommand
import com.heymoa.billing.presentation.api.dto.BillingPaymentRetriedResponse
import com.heymoa.billing.presentation.api.dto.BillingSetupCreatedResponse
import com.heymoa.billing.presentation.api.dto.BillingSetupStatusResponse
import com.heymoa.billing.presentation.api.dto.CreateBillingSetupRequest
import com.heymoa.billing.presentation.api.dto.RetryBillingPaymentRequest
import com.heymoa.billing.presentation.api.dto.WorkspaceBillingResponse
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

/**
 * 공간 결제(PRO-75 첫 구매). 명령은 PG 를 부르지 않는다 — 발급·승인은 `BillingTickScheduler` 가 하고 화면은 [getMyBillingSetup] 을
 * polling 한다. 권한·상태 검사는 Service 가 하고 allowedActions 는 화면 분기용이다.
 */
@RestController
class BillingController(
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val createBillingSetupService: CreateBillingSetupService,
    private val completeBillingSetupService: CompleteBillingSetupService,
    private val cancelBillingSetupService: CancelBillingSetupService,
    private val getMyBillingSetupService: GetMyBillingSetupService,
    private val retryBillingPaymentService: RetryBillingPaymentService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/billing")
    fun getWorkspaceBilling(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceBillingResponse>> {
        val result = getWorkspaceBillingService(workspaceId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceBillingResponse.from(result)))
    }

    /** 새로 연 등록은 201, 같은 키 재전송·본인 진행 중 등록을 돌려주면 200 이다(그때는 등록 파라미터가 없다). */
    @PostMapping("/v1/workspaces/{workspaceId}/billing/setups")
    fun createBillingSetup(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: CreateBillingSetupRequest,
    ): ResponseEntity<AppResponse<BillingSetupCreatedResponse>> {
        val command = CreateBillingSetupCommand(
            workspaceId = workspaceId,
            userId = principal.userId,
            purpose = request.purpose,
            requestKey = request.requestKey,
            expectedProductVersion = request.expectedProductVersion,
            agreementVersion = request.agreementVersion,
        )
        val result = createBillingSetupService(command)
        val status = if (result.registration != null) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(AppResponse.success(BillingSetupCreatedResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/setups/{setupId}/complete")
    fun completeBillingSetup(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable setupId: String,
    ): ResponseEntity<AppResponse<BillingSetupStatusResponse>> {
        val result = completeBillingSetupService(CompleteBillingSetupCommand(workspaceId, principal.userId, setupId))
        return ResponseEntity.status(
            HttpStatus.ACCEPTED,
        ).body(AppResponse.success(BillingSetupStatusResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/setups/{setupId}/cancel")
    fun cancelBillingSetup(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable setupId: String,
    ): ResponseEntity<AppResponse<BillingSetupStatusResponse>> {
        val result = cancelBillingSetupService(CancelBillingSetupCommand(workspaceId, principal.userId, setupId))
        return ResponseEntity.ok(AppResponse.success(BillingSetupStatusResponse.from(result)))
    }

    @GetMapping("/v1/me/billing/setups/{setupId}")
    fun getMyBillingSetup(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable setupId: String,
    ): ResponseEntity<AppResponse<BillingSetupStatusResponse>> {
        val result = getMyBillingSetupService(principal.userId, setupId)
        return ResponseEntity.ok(AppResponse.success(BillingSetupStatusResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/cycles/{cycleId}/attempts")
    fun retryBillingPayment(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable cycleId: String,
        @Valid @RequestBody request: RetryBillingPaymentRequest,
    ): ResponseEntity<AppResponse<BillingPaymentRetriedResponse>> {
        val command = RetryBillingPaymentCommand(
            workspaceId = workspaceId,
            userId = principal.userId,
            cycleId = cycleId,
            requestKey = request.requestKey,
            expectedFailedAttemptId = request.expectedFailedAttemptId,
            expectedVersion = request.expectedVersion,
            methodVersion = request.methodVersion,
        )
        val result = retryBillingPaymentService(command)
        return ResponseEntity.status(
            HttpStatus.ACCEPTED,
        ).body(AppResponse.success(BillingPaymentRetriedResponse.from(result)))
    }
}

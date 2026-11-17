package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.CancelBillingSetupService
import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.GetMyBillingSetupService
import com.heymoa.billing.application.GetWorkspaceBillingService
import com.heymoa.billing.application.SubmitBillingCardService
import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.dto.SubmitBillingCardCommand
import com.heymoa.billing.presentation.api.dto.BillingSetupCreatedResponse
import com.heymoa.billing.presentation.api.dto.BillingSetupStatusResponse
import com.heymoa.billing.presentation.api.dto.CreateBillingSetupRequest
import com.heymoa.billing.presentation.api.dto.SubmitBillingCardRequest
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

@RestController
class BillingController(
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val createBillingSetupService: CreateBillingSetupService,
    private val submitBillingCardService: SubmitBillingCardService,
    private val cancelBillingSetupService: CancelBillingSetupService,
    private val getMyBillingSetupService: GetMyBillingSetupService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/billing")
    fun getWorkspaceBilling(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceBillingResponse>> {
        val result = getWorkspaceBillingService(workspaceId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceBillingResponse.from(result)))
    }

    /** 새로 연 등록은 201, 같은 키 재전송·본인 진행 중 등록을 돌려주면 200 입니다. */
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
        val status = if (result.created) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(AppResponse.success(BillingSetupCreatedResponse.from(result)))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/billing/setups/{setupId}/card")
    fun submitBillingCard(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable setupId: String,
        @Valid @RequestBody request: SubmitBillingCardRequest,
    ): ResponseEntity<AppResponse<BillingSetupStatusResponse>> {
        val command = SubmitBillingCardCommand(workspaceId, principal.userId, setupId, request.toCredentials())
        val result = submitBillingCardService(command)
        return ResponseEntity.ok(AppResponse.success(BillingSetupStatusResponse.from(result)))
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
}

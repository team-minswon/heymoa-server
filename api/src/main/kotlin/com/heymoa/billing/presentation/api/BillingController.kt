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

/**
 * 공간 결제(PRO-75 첫 구매). 카드 제출([submitBillingCard])만 PG 를 부른다(빌키 발급, 요청 스레드) — 승인은 `BillingTickScheduler` 가 하고
 * 화면은 [getMyBillingSetup] 을 polling 한다. 권한·상태 검사는 Service 가 하고 allowedActions 는 화면 분기용이다.
 */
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

    /** 새로 연 등록은 201, 같은 키 재전송·본인 진행 중 등록을 돌려주면 200 이다. */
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

    /**
     * 카드를 제출해 빌키를 발급받는다(APP-1600). 응답은 등록 조회와 같은 모양이다 — 발급되면 첫 승인을 기다리는 상태, 거절·결과 불명이면 새
     * 등록부터다. 이미 다른 제출이 시작한 등록이면 지금 상태를 돌려준다. 카드 값은 어디에도 남기지 않는다.
     */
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

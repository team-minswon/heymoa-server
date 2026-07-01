package com.realillust.apikey.presentation.api

import com.realillust.apikey.application.ApiKeyService
import com.realillust.apikey.application.ApiKeyStatusFilter
import com.realillust.apikey.presentation.api.dto.ApiKeyListResponse
import com.realillust.apikey.presentation.api.dto.ApiKeyResponse
import com.realillust.apikey.presentation.api.dto.CreateApiKeyRequest
import com.realillust.apikey.presentation.api.dto.CreateApiKeyResponse
import com.realillust.apikey.presentation.api.dto.UpdateApiKeyRequest
import com.realillust.apikey.presentation.api.dto.toResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/api-keys")
class ApiKeyV1Controller(private val apiKeyService: ApiKeyService) {

    @GetMapping
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @RequestParam(defaultValue = "active") status: String,
        @RequestParam(defaultValue = "50") limit: Int,
    ): ResponseEntity<AppResponse<ApiKeyListResponse>> {
        val statusFilter = when (status.lowercase()) {
            "active" -> ApiKeyStatusFilter.ACTIVE
            "revoked" -> ApiKeyStatusFilter.REVOKED
            "all" -> ApiKeyStatusFilter.ALL
            else -> ApiKeyStatusFilter.ACTIVE
        }
        val items = apiKeyService.list(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            status = statusFilter,
            limit = limit,
        ).map { it.toResponse() }

        return ResponseEntity.ok(AppResponse.success(ApiKeyListResponse(items)))
    }

    @PostMapping
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @Valid @RequestBody request: CreateApiKeyRequest,
    ): ResponseEntity<AppResponse<CreateApiKeyResponse>> {
        val result = apiKeyService.create(principal.userId, organizationPublicId, request.name)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(result.toResponse()))
    }

    @PatchMapping("/{keyId}")
    fun update(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable keyId: String,
        @Valid @RequestBody request: UpdateApiKeyRequest,
    ): ResponseEntity<AppResponse<ApiKeyResponse>> {
        val result = apiKeyService.updateName(principal.userId, organizationPublicId, keyId, request.name)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }

    @PostMapping("/{keyId}/revoke")
    fun revoke(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable keyId: String,
    ): ResponseEntity<AppResponse<ApiKeyResponse>> {
        val result = apiKeyService.revoke(principal.userId, organizationPublicId, keyId)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }
}

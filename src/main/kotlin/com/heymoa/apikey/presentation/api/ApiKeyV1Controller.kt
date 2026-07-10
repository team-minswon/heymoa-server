package com.heymoa.apikey.presentation.api

import com.heymoa.apikey.application.CreateApiKeyService
import com.heymoa.apikey.application.GetApiKeysService
import com.heymoa.apikey.application.RevokeApiKeyService
import com.heymoa.apikey.application.UpdateApiKeyNameService
import com.heymoa.apikey.application.dto.ApiKeyCreateResult
import com.heymoa.apikey.application.dto.ApiKeyListItem
import com.heymoa.apikey.presentation.api.dto.ApiKeyListResponse
import com.heymoa.apikey.presentation.api.dto.CreateApiKeyRequest
import com.heymoa.apikey.presentation.api.dto.GetApiKeysParams
import com.heymoa.apikey.presentation.api.dto.UpdateApiKeyRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/api-keys")
class ApiKeyV1Controller(
    private val getApiKeysService: GetApiKeysService,
    private val createApiKeyService: CreateApiKeyService,
    private val updateApiKeyNameService: UpdateApiKeyNameService,
    private val revokeApiKeyService: RevokeApiKeyService,
) {

    @GetMapping
    fun getApiKeys(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @ModelAttribute params: GetApiKeysParams,
    ): ResponseEntity<AppResponse<ApiKeyListResponse>> {
        val result = getApiKeysService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            status = params.toStatusFilter(),
            limit = params.limit,
        )
        val response = ApiKeyListResponse(result)

        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PostMapping
    fun createApiKey(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @Valid @RequestBody request: CreateApiKeyRequest,
    ): ResponseEntity<AppResponse<ApiKeyCreateResult>> {
        val result = createApiKeyService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            name = request.name,
        )
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .body(AppResponse.success(result))
    }

    @PatchMapping("/{keyId}")
    fun updateApiKeyName(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable keyId: String,
        @Valid @RequestBody request: UpdateApiKeyRequest,
    ): ResponseEntity<AppResponse<ApiKeyListItem>> {
        val result = updateApiKeyNameService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            keyId = keyId,
            name = request.name,
        )
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @PostMapping("/{keyId}/revoke")
    fun revokeApiKey(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable keyId: String,
    ): ResponseEntity<AppResponse<ApiKeyListItem>> {
        val result = revokeApiKeyService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            keyId = keyId,
        )
        return ResponseEntity.ok(AppResponse.success(result))
    }
}

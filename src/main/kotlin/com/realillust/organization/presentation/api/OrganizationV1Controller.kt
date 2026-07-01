package com.realillust.organization.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.organization.application.OrganizationService
import com.realillust.organization.presentation.api.dto.OrganizationMemberResponse
import com.realillust.organization.presentation.api.dto.OrganizationResponse
import com.realillust.organization.presentation.api.dto.UpdateOrganizationRequest
import com.realillust.organization.presentation.api.dto.toResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations")
class OrganizationV1Controller(private val organizationService: OrganizationService) {

    @GetMapping
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<List<OrganizationResponse>>> {
        val result = organizationService.getMyOrganizations(principal.userId).map { it.toResponse() }
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @GetMapping("/{publicId}")
    fun detail(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = organizationService.getOrganizationDetail(principal.userId, publicId)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }

    @GetMapping("/{publicId}/members")
    fun members(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<List<OrganizationMemberResponse>>> {
        val result = organizationService.getOrganizationMembers(principal.userId, publicId).map { it.toResponse() }
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @PatchMapping("/{publicId}")
    fun update(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
        @Valid @RequestBody request: UpdateOrganizationRequest,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = organizationService.updateOrganizationName(principal.userId, publicId, request.name)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }
}

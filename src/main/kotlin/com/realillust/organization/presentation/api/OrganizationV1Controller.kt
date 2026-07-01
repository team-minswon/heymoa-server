package com.realillust.organization.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.organization.application.GetOrganizationDetailService
import com.realillust.organization.application.GetOrganizationMembersService
import com.realillust.organization.application.GetOrganizationsForUserService
import com.realillust.organization.application.UpdateOrganizationNameService
import com.realillust.organization.application.dto.OrganizationMemberResult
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
class OrganizationV1Controller(
    private val getOrganizationsForUserService: GetOrganizationsForUserService,
    private val getOrganizationDetailService: GetOrganizationDetailService,
    private val getOrganizationMembersService: GetOrganizationMembersService,
    private val updateOrganizationNameService: UpdateOrganizationNameService,
) {

    @GetMapping
    fun getOrganizations(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<List<OrganizationResponse>>> {
        val result = getOrganizationsForUserService(userId = principal.userId)
        val response = result.map { it.toResponse() }
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @GetMapping("/{publicId}")
    fun getOrganization(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = getOrganizationDetailService(
            userId = principal.userId,
            publicId = publicId,
        )
        val response = result.toResponse()
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @GetMapping("/{publicId}/members")
    fun getOrganizationMembers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<List<OrganizationMemberResult>>> {
        val result = getOrganizationMembersService(
            userId = principal.userId,
            publicId = publicId,
        )
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @PatchMapping("/{publicId}")
    fun updateOrganizationName(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
        @Valid @RequestBody request: UpdateOrganizationRequest,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = updateOrganizationNameService(
            userId = principal.userId,
            organizationPublicId = publicId,
            name = request.name,
        )
        val response = result.toResponse()
        return ResponseEntity.ok(AppResponse.success(response))
    }
}

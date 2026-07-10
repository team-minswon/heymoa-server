package com.heymoa.organization.presentation.api.dto

import com.heymoa.organization.application.dto.OrganizationDetailResult
import com.heymoa.organization.application.dto.OrganizationSummaryResult
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode

data class OrganizationResponse(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long? = null,
)

fun OrganizationSummaryResult.toResponse(): OrganizationResponse = OrganizationResponse(
    publicId = publicId,
    name = name,
    role = role,
    planCode = planCode,
)

fun OrganizationDetailResult.toResponse(): OrganizationResponse = OrganizationResponse(
    publicId = publicId,
    name = name,
    role = role,
    planCode = planCode,
    memberCount = memberCount,
)

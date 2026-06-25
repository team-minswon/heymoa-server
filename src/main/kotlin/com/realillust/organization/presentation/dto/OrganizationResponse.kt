package com.realillust.organization.presentation.dto

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode

data class OrganizationResponse(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long? = null,
)

fun OrganizationSummaryResult.toResponse(): OrganizationResponse =
    OrganizationResponse(
        publicId = publicId,
        name = name,
        role = role,
        planCode = planCode,
    )

fun OrganizationDetailResult.toResponse(): OrganizationResponse =
    OrganizationResponse(
        publicId = publicId,
        name = name,
        role = role,
        planCode = planCode,
        memberCount = memberCount,
    )

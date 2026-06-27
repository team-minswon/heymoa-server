package com.realillust.organization.application.dto

import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode

data class OrganizationDetailResult(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long,
)

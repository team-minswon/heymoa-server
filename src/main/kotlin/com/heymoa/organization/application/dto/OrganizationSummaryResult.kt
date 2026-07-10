package com.heymoa.organization.application.dto

import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import com.querydsl.core.annotations.QueryProjection

data class OrganizationSummaryResult @QueryProjection constructor(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
)

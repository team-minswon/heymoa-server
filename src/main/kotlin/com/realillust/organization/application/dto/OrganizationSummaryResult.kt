package com.realillust.organization.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode

data class OrganizationSummaryResult @QueryProjection constructor(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
)

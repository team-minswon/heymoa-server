package com.realillust.organization.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.organization.domain.OrganizationRole
import java.time.Instant

data class OrganizationMemberResult @QueryProjection constructor(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)

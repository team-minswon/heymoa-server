package com.heymoa.organization.application.dto

import com.heymoa.organization.domain.OrganizationRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class OrganizationMemberResult @QueryProjection constructor(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)

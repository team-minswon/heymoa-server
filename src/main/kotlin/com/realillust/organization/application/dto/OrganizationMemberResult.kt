package com.realillust.organization.application.dto

import com.realillust.organization.domain.OrganizationRole
import java.time.Instant

data class OrganizationMemberResult(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)

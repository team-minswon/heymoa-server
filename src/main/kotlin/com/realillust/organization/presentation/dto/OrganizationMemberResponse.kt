package com.realillust.organization.presentation.dto

import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.domain.OrganizationRole
import java.time.Instant

data class OrganizationMemberResponse(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)

fun OrganizationMemberResult.toResponse(): OrganizationMemberResponse =
    OrganizationMemberResponse(
        userId = userId,
        name = name,
        email = email,
        image = image,
        role = role,
        joinedAt = joinedAt,
    )

package com.realillust.organization.application.dto

import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode

data class OrganizationDetailResult(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long,
) {
    companion object {
        fun from(
            organization: Organization,
            role: OrganizationRole,
            planCode: PlanCode,
            memberCount: Long,
        ): OrganizationDetailResult = OrganizationDetailResult(
            publicId = organization.publicId,
            name = organization.name,
            role = role,
            planCode = planCode,
            memberCount = memberCount,
        )
    }
}

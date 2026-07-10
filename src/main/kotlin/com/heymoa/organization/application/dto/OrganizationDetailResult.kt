package com.heymoa.organization.application.dto

import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode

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

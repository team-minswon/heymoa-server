package com.heymoa.organization.application

import com.heymoa.organization.application.dto.OrganizationMemberResult
import com.heymoa.organization.application.dto.OrganizationSummaryResult

interface OrganizationDao {
    fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult>
    fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult>
}

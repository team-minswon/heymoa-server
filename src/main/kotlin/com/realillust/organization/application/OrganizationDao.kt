package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.dto.OrganizationSummaryResult

interface OrganizationDao {
    fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult>
    fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult>
}

package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationSummaryResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetOrganizationsForUserService(private val organizationDao: OrganizationDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: Long): List<OrganizationSummaryResult> = organizationDao.findMyOrganizations(userId)
}

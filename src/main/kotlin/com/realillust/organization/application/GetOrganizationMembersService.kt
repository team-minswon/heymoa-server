package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationMemberResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetOrganizationMembersService(
    private val organizationDao: OrganizationDao,
    private val organizationAccessHandler: OrganizationAccessHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: Long, publicId: String): List<OrganizationMemberResult> {
        organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = publicId,
        )
        return organizationDao.findMembersByOrganizationPublicId(publicId)
    }
}

package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.OrganizationRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateOrganizationNameService(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationAccessHandler: OrganizationAccessHandler,
) {
    @Transactional
    operator fun invoke(userId: Long, organizationPublicId: String, name: String): OrganizationDetailResult {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )

        organization.rename(name)
        val saved = organizationRepository.save(organization)

        val entitlement = organizationEntitlementRepository.findByOrganizationId(saved.id)
            ?: throw OrganizationNotFoundException()

        return OrganizationDetailResult.from(
            organization = saved,
            role = OrganizationRole.OWNER,
            planCode = entitlement.planCode,
            memberCount = organizationMemberRepository.countByOrganizationId(saved.id),
        )
    }
}

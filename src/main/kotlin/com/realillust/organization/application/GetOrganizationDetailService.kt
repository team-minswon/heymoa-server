package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.exception.OrganizationNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetOrganizationDetailService(
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationAccessHandler: OrganizationAccessHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: Long, publicId: String): OrganizationDetailResult {
        val (organization, member) = organizationAccessHandler.findOrganizationAndMembership(
            userId = userId,
            organizationPublicId = publicId,
        )
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)
            ?: throw OrganizationNotFoundException()

        return OrganizationDetailResult.from(
            organization = organization,
            role = member.role,
            planCode = entitlement.planCode,
            memberCount = organizationMemberRepository.countByOrganizationId(organization.id),
        )
    }
}

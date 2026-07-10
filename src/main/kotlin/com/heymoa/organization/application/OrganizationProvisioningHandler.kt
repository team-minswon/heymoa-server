package com.heymoa.organization.application

import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationEntitlement
import com.heymoa.organization.domain.OrganizationMember
import com.heymoa.organization.domain.OrganizationPublicIdGenerator
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class OrganizationProvisioningHandler(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationPublicIdGenerator: OrganizationPublicIdGenerator,
) {
    @Transactional
    fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization {
        val organization = organizationRepository.save(
            Organization(
                publicId = organizationPublicIdGenerator.generate(),
                name = "$userName's personal organization",
            ),
        )

        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = userId,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )

        return organization
    }
}

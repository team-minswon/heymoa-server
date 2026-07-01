package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationDao: OrganizationDao,
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val organizationProvisioningHandler: OrganizationProvisioningHandler,
) {

    @Transactional
    fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization =
        organizationProvisioningHandler.createDefaultOrganizationForNewUser(
            userId = userId,
            userName = userName,
        )

    @Transactional(readOnly = true)
    fun getOrganizationsForUser(userId: Long): List<OrganizationSummaryResult> =
        organizationDao.findMyOrganizations(userId)

    @Transactional(readOnly = true)
    fun getOrganizationDetail(userId: Long, publicId: String): OrganizationDetailResult {
        val (organization, member) = organizationAccessHandler.findOrganizationAndMembership(
            userId = userId,
            organizationPublicId = publicId,
        )
        return toDetailResult(organization, member.role)
    }

    @Transactional(readOnly = true)
    fun getOrganizationMembers(userId: Long, publicId: String): List<OrganizationMemberResult> {
        organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = publicId,
        )
        return organizationDao.findMembersByOrganizationPublicId(publicId)
    }

    @Transactional(readOnly = true)
    fun requireOwner(userId: Long, publicId: String): Organization = organizationAccessHandler.requireOwner(
        userId = userId,
        organizationPublicId = publicId,
    )

    @Transactional(readOnly = true)
    fun requireMember(userId: Long, publicId: String): Organization = organizationAccessHandler.requireMember(
        userId = userId,
        organizationPublicId = publicId,
    )

    @Transactional
    fun updateOrganizationName(userId: Long, organizationPublicId: String, name: String): OrganizationDetailResult {
        val organization = organizationAccessHandler.requireOwner(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )

        organization.rename(name)
        val saved = organizationRepository.save(organization)
        return toDetailResult(saved, OrganizationRole.OWNER)
    }

    private fun toDetailResult(organization: Organization, role: OrganizationRole): OrganizationDetailResult {
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)
            ?: throw OrganizationNotFoundException()

        return OrganizationDetailResult(
            publicId = organization.publicId,
            name = organization.name,
            role = role,
            planCode = entitlement.planCode,
            memberCount = organizationMemberRepository.countByOrganizationId(organization.id),
        )
    }
}

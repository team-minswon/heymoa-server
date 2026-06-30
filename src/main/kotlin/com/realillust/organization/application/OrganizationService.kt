package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationPublicIdGenerator
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.user.application.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationPublicIdGenerator: OrganizationPublicIdGenerator,
    private val organizationDao: OrganizationDao,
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

    @Transactional(readOnly = true)
    fun getMyOrganizations(userId: Long): List<OrganizationSummaryResult> =
        organizationDao.findMyOrganizations(userId)

    @Transactional(readOnly = true)
    fun getOrganizationDetail(userId: Long, publicId: String): OrganizationDetailResult {
        val (organization, member) = findOrganizationAndMembership(userId, publicId)
        return toDetailResult(organization, member.role)
    }

    @Transactional(readOnly = true)
    fun getOrganizationMembers(userId: Long, publicId: String): List<OrganizationMemberResult> {
        findOrganizationAndMembership(userId, publicId)
        return organizationDao.findMembersByOrganizationPublicId(publicId)
    }

    @Transactional(readOnly = true)
    fun requireOwner(userId: Long, publicId: String): Organization {
        val (organization, member) = findOrganizationAndMembership(userId, publicId)
        if (member.role != OrganizationRole.OWNER) {
            throw OrganizationForbiddenException()
        }
        return organization
    }

    @Transactional(readOnly = true)
    fun requireMember(userId: Long, publicId: String): Organization {
        val (organization) = findOrganizationAndMembership(userId, publicId)
        return organization
    }

    @Transactional
    fun updateOrganizationName(userId: Long, publicId: String, name: String): OrganizationDetailResult {
        val (organization, member) = findOrganizationAndMembership(userId, publicId)
        if (member.role != OrganizationRole.OWNER) {
            throw OrganizationForbiddenException()
        }

        organization.rename(name)
        val saved = organizationRepository.save(organization)
        return toDetailResult(saved, member.role)
    }

    private fun findOrganizationAndMembership(userId: Long, publicId: String): Pair<Organization, OrganizationMember> {
        val organization = organizationRepository.findByPublicId(publicId) ?: throw OrganizationNotFoundException()
        val member = organizationMemberRepository.findByOrganizationIdAndUserId(organization.id, userId)
            ?: throw OrganizationNotFoundException()

        return organization to member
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

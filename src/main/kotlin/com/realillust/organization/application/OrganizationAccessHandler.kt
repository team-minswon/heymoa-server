package com.realillust.organization.application

import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class OrganizationAccessHandler(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
) {
    @Transactional(readOnly = true)
    fun requireOwner(userId: Long, organizationPublicId: String): Organization {
        val (organization, member) = findOrganizationAndMembership(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        if (member.role != OrganizationRole.OWNER) {
            throw OrganizationForbiddenException()
        }
        return organization
    }

    @Transactional(readOnly = true)
    fun requireMember(userId: Long, organizationPublicId: String): Organization {
        val (organization) = findOrganizationAndMembership(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        return organization
    }

    @Transactional(readOnly = true)
    fun findOrganizationAndMembership(
        userId: Long,
        organizationPublicId: String,
    ): Pair<Organization, OrganizationMember> {
        val organization = organizationRepository.findByPublicId(organizationPublicId)
            ?: throw OrganizationNotFoundException()
        val member = organizationMemberRepository.findByOrganizationIdAndUserId(
            organizationId = organization.id,
            userId = userId,
        ) ?: throw OrganizationNotFoundException()

        return organization to member
    }
}

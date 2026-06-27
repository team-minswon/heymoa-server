package com.realillust.organization.infra.persistence

import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.domain.OrganizationMember
import org.springframework.stereotype.Repository

@Repository
class OrganizationMemberRepositoryImpl(private val organizationMemberJpaRepository: OrganizationMemberJpaRepository) :
    OrganizationMemberRepository {
    override fun save(member: OrganizationMember): OrganizationMember = organizationMemberJpaRepository.save(member)

    override fun findAllByUserId(userId: Long): List<OrganizationMember> =
        organizationMemberJpaRepository.findAllByUserIdOrderByCreatedAtAsc(userId)

    override fun findAllByOrganizationId(organizationId: Long): List<OrganizationMember> =
        organizationMemberJpaRepository.findAllByOrganizationIdOrderByJoinedAtAsc(organizationId)

    override fun findByOrganizationIdAndUserId(organizationId: Long, userId: Long): OrganizationMember? =
        organizationMemberJpaRepository.findByOrganizationIdAndUserId(organizationId, userId)

    override fun countByOrganizationId(organizationId: Long): Long =
        organizationMemberJpaRepository.countByOrganizationId(organizationId)
}

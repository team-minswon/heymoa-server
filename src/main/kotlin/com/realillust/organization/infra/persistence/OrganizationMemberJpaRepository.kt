package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.OrganizationMember
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationMemberJpaRepository : JpaRepository<OrganizationMember, Long> {
    fun findAllByUserIdOrderByCreatedAtAsc(userId: Long): List<OrganizationMember>
    fun findAllByOrganizationIdOrderByJoinedAtAsc(organizationId: Long): List<OrganizationMember>
    fun findByOrganizationIdAndUserId(organizationId: Long, userId: Long): OrganizationMember?
    fun countByOrganizationId(organizationId: Long): Long
}

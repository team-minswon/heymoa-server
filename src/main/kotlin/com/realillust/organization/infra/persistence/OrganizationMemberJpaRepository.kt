package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.OrganizationMember
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationMemberJpaRepository : JpaRepository<OrganizationMember, Long> {
    fun findAllByUserId(userId: Long): List<OrganizationMember>
}

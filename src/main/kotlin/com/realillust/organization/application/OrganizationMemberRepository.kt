package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationMember

interface OrganizationMemberRepository {
    fun save(member: OrganizationMember): OrganizationMember
    fun findAllByUserId(userId: Long): List<OrganizationMember>
    fun findAllByOrganizationId(organizationId: Long): List<OrganizationMember>
    fun findByOrganizationIdAndUserId(organizationId: Long, userId: Long): OrganizationMember?
    fun countByOrganizationId(organizationId: Long): Long
}

package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationMember

interface OrganizationMemberRepository {
    fun save(member: OrganizationMember): OrganizationMember
    fun findAllByUserId(userId: Long): List<OrganizationMember>
}

package com.realillust.organization.application

import com.realillust.organization.domain.Organization

interface OrganizationRepository {
    fun save(organization: Organization): Organization
    fun findById(id: Long): Organization?
    fun findByPublicId(publicId: String): Organization?
    fun count(): Long
}

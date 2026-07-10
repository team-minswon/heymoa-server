package com.heymoa.organization.application

import com.heymoa.organization.domain.Organization

interface OrganizationRepository {
    fun save(organization: Organization): Organization
    fun findById(id: Long): Organization?
    fun findByPublicId(publicId: String): Organization?
    fun count(): Long
}

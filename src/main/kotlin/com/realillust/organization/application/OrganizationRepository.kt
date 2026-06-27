package com.realillust.organization.application

import com.realillust.organization.domain.Organization

interface OrganizationRepository {
    fun save(organization: Organization): Organization
    fun count(): Long
}

package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationEntitlement

interface OrganizationEntitlementRepository {
    fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}

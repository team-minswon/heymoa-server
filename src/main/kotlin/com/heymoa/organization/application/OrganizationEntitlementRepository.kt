package com.heymoa.organization.application

import com.heymoa.organization.domain.OrganizationEntitlement

interface OrganizationEntitlementRepository {
    fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}

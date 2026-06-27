package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.OrganizationEntitlement
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationEntitlementJpaRepository : JpaRepository<OrganizationEntitlement, Long> {
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}

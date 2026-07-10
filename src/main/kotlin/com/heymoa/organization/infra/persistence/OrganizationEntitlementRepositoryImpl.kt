package com.heymoa.organization.infra.persistence

import com.heymoa.organization.application.OrganizationEntitlementRepository
import com.heymoa.organization.domain.OrganizationEntitlement
import org.springframework.stereotype.Repository

@Repository
class OrganizationEntitlementRepositoryImpl(
    private val organizationEntitlementJpaRepository: OrganizationEntitlementJpaRepository,
) : OrganizationEntitlementRepository {
    override fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement =
        organizationEntitlementJpaRepository.save(entitlement)

    override fun findByOrganizationId(organizationId: Long): OrganizationEntitlement? =
        organizationEntitlementJpaRepository.findByOrganizationId(organizationId)
}

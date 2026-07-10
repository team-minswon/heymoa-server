package com.heymoa.organization.infra.persistence

import com.heymoa.organization.domain.Organization
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationJpaRepository : JpaRepository<Organization, Long> {
    fun findByPublicId(publicId: String): Organization?
}

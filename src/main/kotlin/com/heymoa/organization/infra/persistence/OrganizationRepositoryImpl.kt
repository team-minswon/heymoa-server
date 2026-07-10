package com.heymoa.organization.infra.persistence

import com.heymoa.organization.application.OrganizationRepository
import com.heymoa.organization.domain.Organization
import org.springframework.stereotype.Repository

@Repository
class OrganizationRepositoryImpl(private val organizationJpaRepository: OrganizationJpaRepository) :
    OrganizationRepository {
    override fun save(organization: Organization): Organization = organizationJpaRepository.save(organization)

    override fun findById(id: Long): Organization? = organizationJpaRepository.findById(id).orElse(null)

    override fun findByPublicId(publicId: String): Organization? = organizationJpaRepository.findByPublicId(publicId)

    override fun count(): Long = organizationJpaRepository.count()
}

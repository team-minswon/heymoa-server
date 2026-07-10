package com.heymoa.organization.application

import com.heymoa.organization.domain.Organization
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateDefaultOrganizationService(private val organizationProvisioningHandler: OrganizationProvisioningHandler) {
    @Transactional
    operator fun invoke(userId: Long, userName: String): Organization =
        organizationProvisioningHandler.createDefaultOrganizationForNewUser(
            userId = userId,
            userName = userName,
        )
}

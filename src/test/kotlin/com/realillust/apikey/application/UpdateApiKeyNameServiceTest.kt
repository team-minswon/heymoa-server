package com.realillust.apikey.application

import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class UpdateApiKeyNameServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val updateApiKeyNameService: UpdateApiKeyNameService,
) : AbstractIntegrationTest() {

    @Test
    fun `API 키 이름을 변경한다`() {
        val owner = createUser("apikey-rename@example.com")
        createOrganization(owner, "org_apikeyrename")
        val created = createApiKeyService(owner.id, "org_apikeyrename", "Old")

        val renamed = updateApiKeyNameService(owner.id, "org_apikeyrename", created.id, "New")

        assertThat(renamed.name).isEqualTo("New")
        assertThat(apiKeyRepository.findByKeyId(created.id)?.name).isEqualTo("New")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "API Key User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(
        user: User,
        publicId: String,
        role: OrganizationRole = OrganizationRole.OWNER,
    ): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = role),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}

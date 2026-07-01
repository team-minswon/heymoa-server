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

class GetApiKeysServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val getApiKeysService: GetApiKeysService,
) : AbstractIntegrationTest() {

    @Test
    fun `조직에 생성된 API 키 목록을 조회한다`() {
        val owner = createUser("apikey-list@example.com")
        val org = createOrganization(owner, "org_apikeygetlist")

        createApiKeyService(owner.id, "org_apikeygetlist", "Key1")
        createApiKeyService(owner.id, "org_apikeygetlist", "Key2")

        val result = getApiKeysService(owner.id, "org_apikeygetlist", ApiKeyStatusFilter.ALL, 10)

        assertThat(result.size).isEqualTo(2)
        assertThat(result.map { it.name }).containsExactlyInAnyOrder("Key1", "Key2")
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

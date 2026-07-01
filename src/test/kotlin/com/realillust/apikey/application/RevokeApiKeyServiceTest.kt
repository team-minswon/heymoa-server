package com.realillust.apikey.application

import com.realillust.apikey.application.exception.ApiKeyNotFoundException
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
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class RevokeApiKeyServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val revokeApiKeyService: RevokeApiKeyService,
) : AbstractIntegrationTest() {

    @Test
    fun `API 키를 폐기하고 같은 키를 다시 폐기해도 성공한다`() {
        val owner = createUser("apikey-revoke@example.com")
        createOrganization(owner, "org_apikeyrevoke")
        val created = createApiKeyService(owner.id, "org_apikeyrevoke", "Revoke")

        val revoked = revokeApiKeyService(owner.id, "org_apikeyrevoke", created.id)
        val revokedAgain = revokeApiKeyService(owner.id, "org_apikeyrevoke", created.id)

        assertThat(revoked.status).isEqualTo("REVOKED")
        assertThat(revokedAgain.status).isEqualTo("REVOKED")
        assertThat(apiKeyRepository.findByKeyId(created.id)?.revokedAt).isNotNull
    }

    @Test
    fun `다른 organization의 key는 찾을 수 없음으로 처리한다`() {
        val owner = createUser("apikey-owner@example.com")
        val other = createUser("apikey-other@example.com")
        createOrganization(owner, "org_apikeyowner")
        createOrganization(other, "org_apikeyother")
        val created = createApiKeyService(owner.id, "org_apikeyowner", "Owner key")

        assertThatThrownBy {
            revokeApiKeyService(other.id, "org_apikeyother", created.id)
        }.isInstanceOf(ApiKeyNotFoundException::class.java)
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

package com.realillust.apikey.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.domain.ApiKey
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

class ApiKeyRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `API key를 저장하고 key id와 active hash로 조회한다`() {
        val user = createUser("apikey-repository@example.com")
        val organization = createOrganization(user, "org_apikeyrepo")
        val apiKey = apiKeyRepository.save(
            ApiKey(
                keyId = "key_repository123",
                organizationId = organization.id,
                name = "Repository key",
                secretKeyHash = "repository-hash",
                secretSuffix = "a1B2",
                createdByUserId = user.id,
            ),
        )

        val byKeyId = apiKeyRepository.findByKeyId("key_repository123")
        val byHash = apiKeyRepository.findActiveBySecretKeyHash("repository-hash")

        assertThat(apiKey.id).isGreaterThan(0)
        assertThat(byKeyId?.organizationId).isEqualTo(organization.id)
        assertThat(byKeyId?.createdByUserId).isEqualTo(user.id)
        assertThat(byHash?.keyId).isEqualTo("key_repository123")
    }

    @Test
    fun `revoked API key는 active hash 조회에서 제외된다`() {
        val user = createUser("apikey-revoked-repository@example.com")
        val organization = createOrganization(user, "org_apikeyrevoked")
        val apiKey = apiKeyRepository.save(
            ApiKey(
                keyId = "key_revoked123",
                organizationId = organization.id,
                name = "Revoked key",
                secretKeyHash = "revoked-hash",
                secretSuffix = "z9Y8",
                createdByUserId = user.id,
            ),
        )

        apiKey.revoke()
        apiKeyRepository.save(apiKey)

        assertThat(apiKeyRepository.findByKeyId("key_revoked123")?.revokedAt).isNotNull
        assertThat(apiKeyRepository.findActiveBySecretKeyHash("revoked-hash")).isNull()
    }

    private fun createUser(email: String): User = userRepository.save(
        User(
            name = "API Key User",
            email = email,
            emailVerified = true,
            image = null,
        ),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )
        return organization
    }
}

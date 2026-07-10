package com.heymoa.apikey.application

import com.heymoa.apikey.application.exception.ApiKeyAuthenticationException
import com.heymoa.organization.application.OrganizationEntitlementRepository
import com.heymoa.organization.application.OrganizationMemberRepository
import com.heymoa.organization.application.OrganizationRepository
import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationEntitlement
import com.heymoa.organization.domain.OrganizationMember
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ApiKeyAuthenticatorTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val revokeApiKeyService: RevokeApiKeyService,
    private val apiKeyAuthenticator: ApiKeyAuthenticator,
) : AbstractIntegrationTest() {

    @Test
    fun `활성 비밀 키로 인증하면 조직과 키 정보를 반환하고 마지막 사용 시각을 갱신한다`() {
        val owner = createUser("apikey-auth@example.com")
        val organization = createOrganization(owner, "org_apikeyauth")
        val created = createApiKeyService(owner.id, "org_apikeyauth", "Auth key")

        val result = apiKeyAuthenticator.authenticate(created.secretKey)

        assertThat(result.organizationId).isEqualTo(organization.id)
        assertThat(result.apiKeyId).isEqualTo(apiKeyRepository.findByKeyId(created.id)?.id)
        assertThat(result.keyId).isEqualTo(created.id)
        assertThat(apiKeyRepository.findByKeyId(created.id)?.lastUsedAt).isNotNull
    }

    @Test
    fun `sk_live 접두사가 아니면 인증에 실패한다`() {
        assertThatThrownBy {
            apiKeyAuthenticator.authenticate("bad_prefix_secret")
        }.isInstanceOf(ApiKeyAuthenticationException::class.java)
    }

    @Test
    fun `폐기된 키는 인증에 실패한다`() {
        val owner = createUser("apikey-auth-revoked@example.com")
        createOrganization(owner, "org_apikeyauthrevoked")
        val created = createApiKeyService(owner.id, "org_apikeyauthrevoked", "Revoked auth key")
        revokeApiKeyService(owner.id, "org_apikeyauthrevoked", created.id)

        assertThatThrownBy {
            apiKeyAuthenticator.authenticate(created.secretKey)
        }.isInstanceOf(ApiKeyAuthenticationException::class.java)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "API Key Auth User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}

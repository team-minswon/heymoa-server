package com.realillust.apikey.application

import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
import com.realillust.apikey.application.exception.ApiKeyNotFoundException
import com.realillust.apikey.domain.ApiSecretHasher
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

class ApiKeyServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val apiSecretHasher: ApiSecretHasher,
) : AbstractIntegrationTest() {

    @Test
    fun `owner가 API key를 생성하면 secret은 한 번 반환되고 hash만 저장된다`() {
        val owner = createUser("apikey-service-create@example.com")
        createOrganization(owner, "org_apikeyservice")

        val result = apiKeyService.createApiKey(owner.id, "org_apikeyservice", "Production")
        val saved = apiKeyRepository.findByKeyId(result.id)

        assertThat(result.id).startsWith("key_")
        assertThat(result.secretKey).startsWith("sk_live_")
        assertThat(result.maskedKey).isEqualTo("sk_live_..." + result.secretKey.takeLast(4))
        assertThat(saved).isNotNull
        assertThat(saved?.secretKeyHash).isEqualTo(apiSecretHasher.hash(result.secretKey))
        assertThat(saved?.secretKeyHash).isNotEqualTo(result.secretKey)
        assertThat(saved?.secretSuffix).isEqualTo(result.secretKey.takeLast(4))
    }

    @Test
    fun `blank name은 Untitled key로 저장된다`() {
        val owner = createUser("apikey-service-blank@example.com")
        createOrganization(owner, "org_apikeyblank")

        val result = apiKeyService.createApiKey(owner.id, "org_apikeyblank", " ")

        assertThat(result.name).isEqualTo("Untitled key")
        assertThat(apiKeyRepository.findByKeyId(result.id)?.name).isEqualTo("Untitled key")
    }

    @Test
    fun `name이 255자를 넘으면 예외가 발생한다`() {
        val owner = createUser("apikey-service-long@example.com")
        createOrganization(owner, "org_apikeylong")

        assertThatThrownBy {
            apiKeyService.createApiKey(owner.id, "org_apikeylong", "a".repeat(256))
        }.isInstanceOf(ApiKeyInvalidNameException::class.java)
    }

    @Test
    fun `소유자가 아닌 멤버는 API key를 생성할 수 없다`() {
        val member = createUser("apikey-service-member@example.com")
        createOrganization(member, "org_apikeymember", OrganizationRole.MEMBER)

        assertThatThrownBy {
            apiKeyService.createApiKey(member.id, "org_apikeymember", "Member key")
        }.hasMessageContaining("Organization permission denied")
    }

    @Test
    fun `API key 이름을 변경한다`() {
        val owner = createUser("apikey-service-rename@example.com")
        createOrganization(owner, "org_apikeyrename")
        val created = apiKeyService.createApiKey(owner.id, "org_apikeyrename", "Old")

        val renamed = apiKeyService.updateApiKeyName(owner.id, "org_apikeyrename", created.id, "New")

        assertThat(renamed.name).isEqualTo("New")
        assertThat(apiKeyRepository.findByKeyId(created.id)?.name).isEqualTo("New")
    }

    @Test
    fun `API key를 폐기하고 같은 key를 다시 폐기해도 성공한다`() {
        val owner = createUser("apikey-service-revoke@example.com")
        createOrganization(owner, "org_apikeyrevoke")
        val created = apiKeyService.createApiKey(owner.id, "org_apikeyrevoke", "Revoke")

        val revoked = apiKeyService.revokeApiKey(owner.id, "org_apikeyrevoke", created.id)
        val revokedAgain = apiKeyService.revokeApiKey(owner.id, "org_apikeyrevoke", created.id)

        assertThat(revoked.status).isEqualTo("REVOKED")
        assertThat(revokedAgain.status).isEqualTo("REVOKED")
        assertThat(apiKeyRepository.findByKeyId(created.id)?.revokedAt).isNotNull
    }

    @Test
    fun `다른 organization의 key는 찾을 수 없음으로 처리한다`() {
        val owner = createUser("apikey-service-owner@example.com")
        val other = createUser("apikey-service-other@example.com")
        createOrganization(owner, "org_apikeyowner")
        createOrganization(other, "org_apikeyother")
        val created = apiKeyService.createApiKey(owner.id, "org_apikeyowner", "Owner key")

        assertThatThrownBy {
            apiKeyService.revokeApiKey(other.id, "org_apikeyother", created.id)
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

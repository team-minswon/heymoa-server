package com.realillust.apikey.application

import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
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

class CreateApiKeyServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val apiSecretHasher: ApiSecretHasher,
) : AbstractIntegrationTest() {

    @Test
    fun `소유자가 API 키를 생성하면 비밀 키는 한 번 반환되고 해시만 저장된다`() {
        val owner = createUser("apikey-create-success@example.com")
        createOrganization(owner, "org_apikeycreate")

        val result = createApiKeyService(owner.id, "org_apikeycreate", "Production")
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
        val owner = createUser("apikey-create-blank@example.com")
        createOrganization(owner, "org_apikeyblank")

        val result = createApiKeyService(owner.id, "org_apikeyblank", " ")

        assertThat(result.name).isEqualTo("Untitled key")
        assertThat(apiKeyRepository.findByKeyId(result.id)?.name).isEqualTo("Untitled key")
    }

    @Test
    fun `name이 255자를 넘으면 예외가 발생한다`() {
        val owner = createUser("apikey-create-long@example.com")
        createOrganization(owner, "org_apikeylong")

        assertThatThrownBy {
            createApiKeyService(owner.id, "org_apikeylong", "a".repeat(256))
        }.isInstanceOf(ApiKeyInvalidNameException::class.java)
    }

    @Test
    fun `소유자가 아닌 멤버는 API 키를 생성할 수 없다`() {
        val member = createUser("apikey-create-member@example.com")
        createOrganization(member, "org_apikeymember", OrganizationRole.MEMBER)

        assertThatThrownBy {
            createApiKeyService(member.id, "org_apikeymember", "Member key")
        }.hasMessageContaining("조직 권한이 없습니다")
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

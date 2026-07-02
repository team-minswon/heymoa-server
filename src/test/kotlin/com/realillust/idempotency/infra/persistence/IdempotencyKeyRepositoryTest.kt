package com.realillust.idempotency.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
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
import java.time.Duration
import java.time.Instant

class IdempotencyKeyRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `멱등성 키를 저장하고 범위 키로 조회할 수 있다`() {
        val owner = createUser("idempotency-repo@example.com")
        val organization = createOrganization(owner, "org_common_idempotency")
        val apiKey = createApiKeyService(owner.id, organization.publicId, "Idempotency key")
        val apiKeyEntity = requireNotNull(apiKeyRepository.findByKeyId(apiKey.id))
        val now = Instant.now()

        val saved = idempotencyKeyRepository.save(
            IdempotencyKey(
                organizationId = organization.id,
                apiKeyId = apiKeyEntity.id,
                idempotencyKey = "test-key-123",
                requestFingerprint = "a".repeat(64),
                status = IdempotencyKeyStatus.PROCESSING,
                lockedUntil = now.plus(Duration.ofMinutes(5)),
                expiresAt = now.plus(Duration.ofHours(24)),
            ),
        )

        val found = idempotencyKeyRepository.findByScopedKey(
            organizationId = organization.id,
            apiKeyId = apiKeyEntity.id,
            idempotencyKey = "test-key-123",
        )

        assertThat(saved.id).isGreaterThan(0)
        assertThat(found).isNotNull
        assertThat(found?.requestFingerprint).isEqualTo("a".repeat(64))
        assertThat(found?.status).isEqualTo(IdempotencyKeyStatus.PROCESSING)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Idempotency Repo User", email = email, emailVerified = true, image = null),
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

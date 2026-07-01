package com.realillust.idempotency.application

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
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
import java.time.OffsetDateTime

class IdempotencyCoordinatorTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
    private val idempotencyCoordinator: IdempotencyCoordinator,
) : AbstractIntegrationTest() {

    @Test
    fun `new key is claimed as processing`() {
        val fixture = createFixture("claim-new@example.com", "org_claim_new")
        val context = fixture.context("claim-key", "f".repeat(64))

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isInstanceOf(IdempotencyClaimResult.Claimed::class.java)
        val stored = idempotencyKeyRepository.findByScopedKey(
            organizationId = fixture.organization.id,
            apiKeyId = fixture.apiKeyId,
            idempotencyKey = "claim-key",
        )
        assertThat(stored?.status).isEqualTo(IdempotencyKeyStatus.PROCESSING)
    }

    @Test
    fun `completed same fingerprint returns replay`() {
        val fixture = createFixture("replay@example.com", "org_replay")
        val context = fixture.context("replay-key", "a".repeat(64))
        idempotencyCoordinator.claim(context)
        idempotencyCoordinator.complete(
            context = context,
            statusCode = 202,
            responseBody = """{"success":true}""",
            contentType = "application/json",
        )

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isEqualTo(
            IdempotencyClaimResult.Replay(
                statusCode = 202,
                responseBody = """{"success":true}""",
                contentType = "application/json",
            ),
        )
    }

    @Test
    fun `same key with different fingerprint returns conflict`() {
        val fixture = createFixture("conflict@example.com", "org_conflict")
        idempotencyCoordinator.claim(fixture.context("conflict-key", "a".repeat(64)))

        val result = idempotencyCoordinator.claim(fixture.context("conflict-key", "b".repeat(64)))

        assertThat(result).isEqualTo(IdempotencyClaimResult.Conflict)
    }

    @Test
    fun `active processing same fingerprint returns in progress`() {
        val fixture = createFixture("progress@example.com", "org_progress")
        val context = fixture.context("progress-key", "c".repeat(64))
        idempotencyCoordinator.claim(context)

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isEqualTo(IdempotencyClaimResult.InProgress)
    }

    @Test
    fun `stale processing same fingerprint can be reclaimed`() {
        val fixture = createFixture("stale@example.com", "org_stale")
        val past = OffsetDateTime.now().minusMinutes(1)
        idempotencyKeyRepository.save(
            IdempotencyKey(
                organizationId = fixture.organization.id,
                apiKeyId = fixture.apiKeyId,
                idempotencyKey = "stale-key",
                requestFingerprint = "d".repeat(64),
                status = IdempotencyKeyStatus.PROCESSING,
                lockedUntil = past,
                expiresAt = past.plusHours(24),
            ),
        )

        val result = idempotencyCoordinator.claim(fixture.context("stale-key", "d".repeat(64)))

        assertThat(result).isInstanceOf(IdempotencyClaimResult.Claimed::class.java)
    }

    private fun createFixture(email: String, organizationPublicId: String): Fixture {
        val owner = userRepository.save(
            User(name = "Idempotency User", email = email, emailVerified = true, image = null),
        )
        val organization = organizationRepository.save(
            Organization(publicId = organizationPublicId, name = organizationPublicId),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = owner.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "idempotency")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        return Fixture(organization = organization, apiKeyId = apiKey.id)
    }

    private data class Fixture(val organization: Organization, val apiKeyId: Long) {
        fun context(idempotencyKey: String, fingerprint: String): IdempotencyRequestContext = IdempotencyRequestContext(
            organizationId = organization.id,
            apiKeyId = apiKeyId,
            idempotencyKey = idempotencyKey,
            requestFingerprint = fingerprint,
        )
    }
}

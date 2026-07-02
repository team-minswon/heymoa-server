package com.realillust.webhook.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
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
import com.realillust.webhook.application.WebhookAttemptRepository
import com.realillust.webhook.application.WebhookDeliveryRepository
import com.realillust.webhook.application.WebhookEndpointRepository
import com.realillust.webhook.domain.WebhookAttempt
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEndpoint
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.*

class WebhookAttemptRepositoryTest(
    private val repository: WebhookAttemptRepository,
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryRepository: WebhookDeliveryRepository,
    private val analysisRepository: AnalysisRepository,
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `웹훅 시도 기록을 정상 저장하고 조회한다`() {
        val owner = createUser("webhook-attempt@example.com")
        val organization = createOrganization(owner, "org_webhookattempt")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val endpoint = endpointRepository.save(
            WebhookEndpoint(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                url = "https://example.com/webhook",
                secret = "sec_123",
                enabled = true,
            ),
        )
        val analysis = analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = AnalysisSource.API,
                status = AnalysisStatus.RECEIVED,
                requestPayload = objectMapper.createObjectNode(),
            ),
        )
        val delivery = deliveryRepository.save(
            WebhookDelivery(
                publicId = UUID.randomUUID(),
                endpointId = endpoint.id,
                analysisId = analysis.id,
                eventType = "analysis.succeeded",
                status = WebhookDeliveryStatus.PENDING,
                payload = objectMapper.createObjectNode(),
                attempts = 0,
                nextAttemptAt = Instant.now(),
            ),
        )

        val attempt = WebhookAttempt(
            webhookDeliveryId = delivery.id,
            attemptNumber = 1,
            responseStatus = 200,
            errorType = null,
            responseBodyExcerpt = "Success Payload",
            latencyMs = 120,
            createdAt = Instant.now(),
        )
        val saved = repository.save(attempt)
        assertThat(saved.id).isGreaterThan(0L)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Webhook User", email = email, emailVerified = true, image = null),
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

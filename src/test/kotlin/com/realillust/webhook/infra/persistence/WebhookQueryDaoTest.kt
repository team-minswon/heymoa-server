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
import com.realillust.webhook.application.WebhookQueryDao
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.domain.WebhookAttempt
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEndpoint
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class WebhookQueryDaoTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryRepository: WebhookDeliveryRepository,
    private val attemptRepository: WebhookAttemptRepository,
    private val webhookQueryDao: WebhookQueryDao,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `웹훅 delivery 목록은 조직 경계를 넘지 않는다`() {
        val owner = createUser("webhook-query-owner@example.com")
        val other = createUser("webhook-query-other@example.com")
        val organization = createOrganization(owner, "org_webhookqueryowner")
        val otherOrganization = createOrganization(other, "org_webhookqueryother")
        val delivery = saveDelivery(organization)
        saveDelivery(otherOrganization)

        val items = webhookQueryDao.findDeliveryListItems(
            organizationId = organization.id,
            filter = WebhookDeliveryFilter(),
            cursor = null,
            limitPlusOne = 10,
        )

        assertThat(items.map { it.deliveryId }).containsExactly(delivery.publicId)
    }

    @Test
    fun `웹훅 delivery 목록은 cursor보다 작은 id만 조회한다`() {
        val owner = createUser("webhook-query-cursor@example.com")
        val organization = createOrganization(owner, "org_webhookquerycursor")
        val oldDelivery = saveDelivery(organization)
        val cursorDelivery = saveDelivery(organization)
        saveDelivery(organization)

        val items = webhookQueryDao.findDeliveryListItems(
            organizationId = organization.id,
            filter = WebhookDeliveryFilter(),
            cursor = cursorDelivery.id,
            limitPlusOne = 10,
        )

        assertThat(items.map { it.deliveryId }).containsExactly(oldDelivery.publicId)
    }

    @Test
    fun `웹훅 attempt 목록은 delivery 소속 조직을 기준으로 조회된다`() {
        val owner = createUser("webhook-query-attempt-owner@example.com")
        val other = createUser("webhook-query-attempt-other@example.com")
        val organization = createOrganization(owner, "org_webhookqueryattemptowner")
        val otherOrganization = createOrganization(other, "org_webhookqueryattemptother")
        val delivery = saveDelivery(organization)
        val attempt = saveAttempt(delivery.id, attemptNumber = 1)
        saveAttempt(saveDelivery(otherOrganization).id, attemptNumber = 1)

        val items = webhookQueryDao.findAttemptListItems(
            organizationId = organization.id,
            deliveryPublicId = delivery.publicId,
            cursor = null,
            limitPlusOne = 10,
        )

        assertThat(items.map { it.cursorId }).containsExactly(attempt.id)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Webhook Query User", email = email, emailVerified = true, image = null),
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

    private fun saveDelivery(organization: Organization): WebhookDelivery {
        val createdKey = createApiKeyService(
            userId = organizationMemberUserId(organization.id),
            organizationPublicId = organization.publicId,
            name = "Webhook query key",
        )
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val analysis = analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = AnalysisSource.API,
                status = AnalysisStatus.SUCCEEDED,
                requestPayload = objectMapper.createObjectNode(),
            ),
        )
        val endpoint = endpointRepository.save(
            WebhookEndpoint(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                url = "https://example.com/webhook",
                secret = null,
                enabled = true,
            ),
        )
        return deliveryRepository.save(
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
    }

    private fun organizationMemberUserId(organizationId: Long): Long =
        requireNotNull(organizationMemberRepository.findAllByOrganizationId(organizationId).firstOrNull()).userId

    private fun saveAttempt(deliveryId: Long, attemptNumber: Int): WebhookAttempt = attemptRepository.save(
        WebhookAttempt(
            webhookDeliveryId = deliveryId,
            attemptNumber = attemptNumber,
            responseStatus = 500,
            errorType = "HTTP_5XX",
            responseBodyExcerpt = "error",
            latencyMs = 100,
            createdAt = Instant.now(),
        ),
    )
}

package com.heymoa.webhook.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.AnalysisRepository
import com.heymoa.analysis.domain.Analysis
import com.heymoa.analysis.domain.AnalysisSource
import com.heymoa.analysis.domain.AnalysisStatus
import com.heymoa.apikey.application.ApiKeyRepository
import com.heymoa.apikey.application.CreateApiKeyService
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
import com.heymoa.webhook.application.WebhookAttemptRepository
import com.heymoa.webhook.application.WebhookDeliveryRepository
import com.heymoa.webhook.application.WebhookEndpointRepository
import com.heymoa.webhook.application.WebhookQueryDao
import com.heymoa.webhook.application.dto.WebhookDeliveryFilter
import com.heymoa.webhook.domain.WebhookAttempt
import com.heymoa.webhook.domain.WebhookDelivery
import com.heymoa.webhook.domain.WebhookDeliveryStatus
import com.heymoa.webhook.domain.WebhookEndpoint
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.*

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

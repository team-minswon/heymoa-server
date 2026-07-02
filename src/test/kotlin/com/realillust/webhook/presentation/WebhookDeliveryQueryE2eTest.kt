package com.realillust.webhook.presentation

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import com.realillust.webhook.application.WebhookAttemptRepository
import com.realillust.webhook.application.WebhookDeliveryRepository
import com.realillust.webhook.application.WebhookEndpointRepository
import com.realillust.webhook.domain.WebhookAttempt
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEndpoint
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

class WebhookDeliveryQueryE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryRepository: WebhookDeliveryRepository,
    private val attemptRepository: WebhookAttemptRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val objectMapper: ObjectMapper,
) : AbstractE2eTest() {

    @Test
    fun `조직 멤버는 웹훅 delivery 목록을 cursor 형식으로 조회한다`() {
        val owner = createUser("webhook-delivery-list@example.com")
        val organization = createOrganization(owner, "org_webhookdeliverylist")
        saveDelivery(owner, organization, WebhookDeliveryStatus.PENDING)
        val latest = saveDelivery(owner, organization, WebhookDeliveryStatus.SUCCEEDED)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("limit", 1)
            .get("/v1/organizations/org_webhookdeliverylist/webhook-deliveries")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].deliveryId", equalTo(latest.publicId.toString()))
            .body("data.items[0].status", equalTo("SUCCEEDED"))
            .body("data.hasNext", equalTo(true))
            .body("data.size", equalTo(1))
            .body("data.lastCursor", notNullValue())
    }

    @Test
    fun `조직 멤버는 웹훅 delivery의 attempt 목록을 조회한다`() {
        val owner = createUser("webhook-attempt-list@example.com")
        val organization = createOrganization(owner, "org_webhookattemptlist")
        val delivery = saveDelivery(owner, organization, WebhookDeliveryStatus.PENDING)
        saveAttempt(delivery.id, attemptNumber = 1)
        val latestAttempt = saveAttempt(delivery.id, attemptNumber = 2)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("limit", 1)
            .get("/v1/organizations/org_webhookattemptlist/webhook-deliveries/${delivery.publicId}/attempts")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].attemptNumber", equalTo(latestAttempt.attemptNumber))
            .body("data.items[0].responseStatus", equalTo(500))
            .body("data.hasNext", equalTo(true))
            .body("data.lastCursor", notNullValue())
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String): User {
        val user = userRepository.save(
            User(name = "Webhook Delivery User", email = email, emailVerified = true, image = null),
        )
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        return user
    }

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

    private fun saveDelivery(
        user: User,
        organization: Organization,
        status: WebhookDeliveryStatus,
    ): WebhookDelivery {
        val createdKey = createApiKeyService(user.id, organization.publicId, "Webhook delivery key")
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
                status = status,
                payload = objectMapper.createObjectNode(),
                attempts = 0,
                nextAttemptAt = Instant.now(),
            ),
        )
    }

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

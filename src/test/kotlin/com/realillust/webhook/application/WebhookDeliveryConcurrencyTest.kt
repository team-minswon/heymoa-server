package com.realillust.webhook.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.ninjasquad.springmockk.MockkBean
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
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEndpoint
import com.realillust.webhook.domain.WebhookEventType
import com.realillust.webhook.infra.persistence.WebhookDeliveryJpaRepository
import io.kotest.matchers.shouldBe
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WebhookDeliveryConcurrencyTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryJpaRepository: WebhookDeliveryJpaRepository,
    private val webhookDeliveryHandler: WebhookDeliveryHandler,
) : AbstractIntegrationTest() {

    @MockkBean
    private lateinit var httpClient: WebhookHttpClient

    @Test
    fun `동시에 여러 스레드가 웹훅 전송을 시도해도 중복 발송되지 않는다`() {
        val user = userRepository.save(
            User(name = "Webhook User", email = "webhook@example.com", emailVerified = true, image = null),
        )
        val organization = organizationRepository.save(
            Organization(publicId = "org_webhook", name = "webhook organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        val createdKey = createApiKeyService(user.id, organization.publicId, "Webhook key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val analysis = analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = AnalysisSource.API,
                status = AnalysisStatus.SUCCEEDED,
                requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test"}}"""),
            ),
        )

        val endpoint = endpointRepository.save(
            WebhookEndpoint(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                url = "https://example.com/webhooks",
                secret = "secret",
                enabled = true,
            ),
        )

        val deliveriesCount = 10
        val savedDeliveryIds = mutableListOf<Long>()

        for (i in 1..deliveriesCount) {
            val delivery = deliveryJpaRepository.save(
                WebhookDelivery(
                    publicId = UUID.randomUUID(),
                    endpointId = endpoint.id,
                    analysisId = analysis.id,
                    eventType = WebhookEventType.ANALYSIS_SUCCEEDED.value,
                    status = WebhookDeliveryStatus.PENDING,
                    payload = ObjectMapper().readTree("""{"success":true}"""),
                    attempts = 0,
                    nextAttemptAt = Instant.now(),
                ),
            )
            savedDeliveryIds.add(delivery.id)
        }

        val callCount = AtomicInteger(0)
        every { httpClient.post(any(), any(), any()) } answers {
            Thread.sleep(100)
            callCount.incrementAndGet()
            WebhookHttpResponse(200, "Success")
        }

        val threadCount = 16
        val executor = Executors.newFixedThreadPool(threadCount)

        repeat(50) {
            executor.submit {
                try {
                    webhookDeliveryHandler.deliverDue(1)
                } catch (e: Exception) {
                    println("Error in delivery: ${e.message}")
                }
            }
        }

        executor.shutdown()
        assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue()

        // 락이 없기 때문에 중복 발송되어 callCount가 10을 초과할 것입니다. (실패 단계)
        assertThat(callCount.get()).isEqualTo(deliveriesCount)

        savedDeliveryIds.forEach { id ->
            val delivery = deliveryJpaRepository.findById(id).orElseThrow()
            delivery.status shouldBe WebhookDeliveryStatus.SUCCEEDED
        }
    }
}

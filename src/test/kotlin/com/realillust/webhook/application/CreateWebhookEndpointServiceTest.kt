package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.organization.domain.Organization
import com.realillust.webhook.application.dto.CreateWebhookEndpointCommand
import com.realillust.webhook.domain.WebhookEndpoint
import com.realillust.webhook.domain.WebhookEndpointPublicIdGenerator
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.util.*

class CreateWebhookEndpointServiceTest :
    DescribeSpec({
        describe("웹훅 엔드포인트 등록") {
            it("성공적으로 웹훅을 데이터베이스에 등록한다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val idGenerator = mockk<WebhookEndpointPublicIdGenerator>()
                val service = CreateWebhookEndpointService(accessHandler, repository, idGenerator)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhookUuid = UUID.randomUUID()
                every { idGenerator.generate() } returns webhookUuid

                val savedWebhook = slot<WebhookEndpoint>()
                every { repository.save(capture(savedWebhook)) } answers { savedWebhook.captured }

                val command = CreateWebhookEndpointCommand(
                    userId = 1L,
                    organizationPublicId = "org-id",
                    url = "https://example.com/webhook",
                    secret = "my-secret",
                    enabled = true,
                )

                val result = service.createWebhookEndpoint(command)

                result.url shouldBe "https://example.com/webhook"
                result.enabled shouldBe true
                result.hasSecret shouldBe true

                verify(exactly = 1) {
                    repository.save(any())
                }
            }
        }
    })

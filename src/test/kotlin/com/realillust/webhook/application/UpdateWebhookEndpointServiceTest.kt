package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.organization.domain.Organization
import com.realillust.webhook.application.dto.UpdateWebhookEndpointCommand
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import com.realillust.webhook.domain.WebhookEndpoint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.util.*

class UpdateWebhookEndpointServiceTest :
    DescribeSpec({
        describe("웹훅 엔드포인트 수정") {
            it("성공적으로 수정을 반영하고 저장한다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val service = UpdateWebhookEndpointService(accessHandler, repository)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhookUuid = UUID.randomUUID()
                val existingWebhook = WebhookEndpoint(
                    publicId = webhookUuid,
                    organizationId = 10L,
                    url = "https://example.com/w1",
                    secret = "old",
                    enabled = true,
                )
                every { repository.findByOrganizationIdAndPublicId(10L, webhookUuid) } returns existingWebhook

                val savedWebhook = slot<WebhookEndpoint>()
                every { repository.save(capture(savedWebhook)) } answers { savedWebhook.captured }

                val command = UpdateWebhookEndpointCommand(
                    userId = 1L,
                    organizationPublicId = "org-id",
                    endpointPublicId = webhookUuid,
                    url = "https://example.com/w1-new",
                    enabled = false,
                    secret = "new-sec",
                )

                val result = service.updateWebhookEndpoint(command)

                result.url shouldBe "https://example.com/w1-new"
                result.enabled shouldBe false
                result.hasSecret shouldBe true
                savedWebhook.captured.secret shouldBe "new-sec"
            }

            it("수정 대상 웹훅이 존재하지 않으면 예외를 던진다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val service = UpdateWebhookEndpointService(accessHandler, repository)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhookUuid = UUID.randomUUID()
                every { repository.findByOrganizationIdAndPublicId(10L, webhookUuid) } returns null

                val command = UpdateWebhookEndpointCommand(
                    userId = 1L,
                    organizationPublicId = "org-id",
                    endpointPublicId = webhookUuid,
                    url = "https://example.com/w1-new",
                    enabled = false,
                    secret = "new-sec",
                )

                shouldThrow<WebhookEndpointNotFoundException> {
                    service.updateWebhookEndpoint(command)
                }
            }
        }
    })

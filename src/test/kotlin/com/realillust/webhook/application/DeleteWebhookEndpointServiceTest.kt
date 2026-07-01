package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.organization.domain.Organization
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import com.realillust.webhook.domain.WebhookEndpoint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.*

class DeleteWebhookEndpointServiceTest :
    DescribeSpec({
        describe("웹훅 엔드포인트 삭제") {
            it("성공적으로 웹훅을 조회하여 영구 삭제한다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val service = DeleteWebhookEndpointService(accessHandler, repository)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhookUuid = UUID.randomUUID()
                val existingWebhook = WebhookEndpoint(
                    publicId = webhookUuid,
                    organizationId = 10L,
                    url = "https://example.com/w1",
                    secret = null,
                    enabled = true,
                )
                every { repository.findByOrganizationIdAndPublicId(10L, webhookUuid) } returns existingWebhook
                every { repository.delete(existingWebhook) } returns Unit

                service.deleteWebhookEndpoint(1L, "org-id", webhookUuid)

                verify(exactly = 1) {
                    repository.delete(existingWebhook)
                }
            }

            it("삭제 대상 웹훅이 존재하지 않으면 예외를 던진다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val service = DeleteWebhookEndpointService(accessHandler, repository)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhookUuid = UUID.randomUUID()
                every { repository.findByOrganizationIdAndPublicId(10L, webhookUuid) } returns null

                shouldThrow<WebhookEndpointNotFoundException> {
                    service.deleteWebhookEndpoint(1L, "org-id", webhookUuid)
                }

                verify(exactly = 0) {
                    repository.delete(any())
                }
            }
        }
    })

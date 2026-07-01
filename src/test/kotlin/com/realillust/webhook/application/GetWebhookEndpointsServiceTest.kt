package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.organization.domain.Organization
import com.realillust.webhook.domain.WebhookEndpoint
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.util.*

class GetWebhookEndpointsServiceTest :
    DescribeSpec({
        describe("웹훅 엔드포인트 목록 조회") {
            it("해당 조직의 모든 웹훅 엔드포인트를 반환한다") {
                val accessHandler = mockk<OrganizationAccessHandler>()
                val repository = mockk<WebhookEndpointRepository>()
                val service = GetWebhookEndpointsService(accessHandler, repository)

                val organization = mockk<Organization>()
                every { organization.id } returns 10L
                every { accessHandler.requireMember(1L, "org-id") } returns organization

                val webhook1 = WebhookEndpoint(
                    publicId = UUID.randomUUID(),
                    organizationId = 10L,
                    url = "https://example.com/w1",
                    secret = null,
                    enabled = true,
                )
                val webhook2 = WebhookEndpoint(
                    publicId = UUID.randomUUID(),
                    organizationId = 10L,
                    url = "https://example.com/w2",
                    secret = "sec",
                    enabled = false,
                )
                every { repository.findAllByOrganizationId(10L) } returns listOf(webhook1, webhook2)

                val result = service.getWebhookEndpoints(1L, "org-id")

                result.size shouldBe 2
                result[0].url shouldBe "https://example.com/w1"
                result[1].enabled shouldBe false
            }
        }
    })

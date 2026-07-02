package com.realillust.acceptance

import com.ninjasquad.springmockk.MockkBean
import com.realillust.analysis.application.AnalysisJobHandler
import com.realillust.analysis.application.ImageAnalysisWorkerClient
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.webhook.application.WebhookDeliveryHandler
import com.realillust.webhook.application.WebhookHttpClient
import com.realillust.webhook.application.WebhookHttpResponse
import com.realillust.webhook.domain.WebhookDeliveryStatus
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class WebhookDeliveryAcceptanceTest : AcceptanceSupport() {

    @Autowired
    private lateinit var analysisJobHandler: AnalysisJobHandler

    @Autowired
    private lateinit var webhookDeliveryHandler: WebhookDeliveryHandler

    @MockkBean
    private lateinit var imageAnalysisWorkerClient: ImageAnalysisWorkerClient

    @MockkBean
    private lateinit var webhookHttpClient: WebhookHttpClient

    @Test
    fun `웹훅 delivery handler는 생성된 delivery를 고객 endpoint로 보내고 attempt를 기록한다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-webhook-delivery@example.com",
            organizationPublicId = "org_acceptance_webhook_delivery",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Webhook delivery acceptance key",
        )
        웹훅_엔드포인트를_등록한다(dashboardUser.accessToken, dashboardUser.organization.publicId)
        every { imageAnalysisWorkerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()
        every { webhookHttpClient.post(any(), any(), any()) } returns WebhookHttpResponse(200, "ok")
        val analysisId = 분석을_접수한다(apiKey.secretKey)
        assertThat(analysisJobHandler.processDueJobs(10)).isEqualTo(1)
        val deliveryId = 웹훅_delivery_목록에서_상태를_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            status = WebhookDeliveryStatus.PENDING,
        )

        val deliveredCount = webhookDeliveryHandler.deliverDue(10)

        assertThat(deliveredCount).isEqualTo(1)
        웹훅_delivery_목록에서_상태를_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            status = WebhookDeliveryStatus.SUCCEEDED,
        )
        웹훅_attempt_목록에서_시도를_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            deliveryId = deliveryId,
            responseStatus = 200,
        )

        val savedAnalysis = findSavedAnalysis(analysisId)
        val savedDelivery = findSavedWebhookDelivery(savedAnalysis)
        assertThat(savedDelivery.status).isEqualTo(WebhookDeliveryStatus.SUCCEEDED)
        assertThat(webhookAttemptJpaRepository.findAll()).hasSize(1)
    }
}

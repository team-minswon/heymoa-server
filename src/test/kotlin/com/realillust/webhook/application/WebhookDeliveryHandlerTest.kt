package com.realillust.webhook.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.webhook.domain.WebhookAttempt
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryPublicIdGenerator
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEndpoint
import com.realillust.webhook.domain.WebhookEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

class WebhookDeliveryHandlerTest {
    private val endpointRepository = mockk<WebhookEndpointRepository>()
    private val deliveryRepository = mockk<WebhookDeliveryRepository>()
    private val httpClient = mockk<WebhookHttpClient>()
    private val webhookAttemptRepository = mockk<WebhookAttemptRepository>()
    private val webhookDeliveryDao = mockk<WebhookDeliveryDao>()
    private val objectMapper = ObjectMapper()
    private val clock = Clock.fixed(Instant.parse("2026-06-30T00:00:00Z"), ZoneOffset.UTC)
    private val properties = WebhookDeliveryProperties(
        fixedDelay = Duration.ofSeconds(10),
        connectTimeout = Duration.ofSeconds(2),
        readTimeout = Duration.ofSeconds(5),
        maxAttempts = 17,
        maxBackoff = Duration.ofHours(6),
        batchSize = 20,
    )
    private val service = WebhookDeliveryHandler(
        endpointRepository = endpointRepository,
        deliveryRepository = deliveryRepository,
        deliveryPublicIdGenerator = WebhookDeliveryPublicIdGenerator(),
        webhookHttpClient = httpClient,
        webhookAttemptRepository = webhookAttemptRepository,
        webhookDeliveryDao = webhookDeliveryDao,
        properties = properties,
        objectMapper = objectMapper,
        clock = clock,
    )

    init {
        every { webhookAttemptRepository.save(any()) } answers { firstArg() }
        every { deliveryRepository.save(any()) } answers { firstArg() }
    }

    @Test
    fun `2xx 응답은 발송을 성공으로 표시한다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(200)

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.SUCCEEDED)
        assertThat(delivery.lastStatusCode).isEqualTo(200)
    }

    @Test
    fun `타임아웃은 재시도를 예약한다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } throws WebhookHttpClientException("타임아웃")

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.PENDING)
        assertThat(delivery.attempts).isEqualTo(1)
        assertThat(delivery.nextAttemptAt).isEqualTo(Instant.now(clock).plusSeconds(1))
    }

    @Test
    fun `408 응답은 재시도를 예약한다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(408)

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.PENDING)
        assertThat(delivery.nextAttemptAt).isEqualTo(Instant.now(clock).plusSeconds(1))
    }

    @Test
    fun `5xx 응답은 재시도를 예약한다`() {
        val delivery = delivery(attempts = 1)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(503)

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.PENDING)
        assertThat(delivery.attempts).isEqualTo(2)
        assertThat(delivery.nextAttemptAt).isEqualTo(Instant.now(clock).plusSeconds(2))
    }

    @Test
    fun `408이 아닌 4xx 응답은 포기 상태로 표시한다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(400)

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.ABANDONED)
        assertThat(delivery.attempts).isEqualTo(1)
    }

    @Test
    fun `17번째 실패 시도는 포기 상태로 표시한다`() {
        val delivery = delivery(attempts = 16)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(500)

        service.deliverDue(1)

        assertThat(delivery.status).isEqualTo(WebhookDeliveryStatus.ABANDONED)
        assertThat(delivery.attempts).isEqualTo(17)
    }

    @Test
    fun `재시도 간격은 1초 2초 4초 8초로 시작한다`() {
        assertThat(service.nextBackoff(1)).isEqualTo(Duration.ofSeconds(1))
        assertThat(service.nextBackoff(2)).isEqualTo(Duration.ofSeconds(2))
        assertThat(service.nextBackoff(3)).isEqualTo(Duration.ofSeconds(4))
        assertThat(service.nextBackoff(4)).isEqualTo(Duration.ofSeconds(8))
    }

    @Test
    fun `재시도 간격은 6시간으로 제한된다`() {
        assertThat(service.nextBackoff(30)).isEqualTo(Duration.ofHours(6))
    }

    @Test
    fun `활성 엔드포인트는 분석 이벤트에 대한 발송을 생성한다`() {
        val analysis = analysis()
        every { endpointRepository.findEnabledByOrganizationId(10L) } returns listOf(endpoint())
        every { deliveryRepository.saveAll(any()) } answers { firstArg() }

        val createdCount = service.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED)

        assertThat(createdCount).isEqualTo(1)
    }

    @Test
    fun `웹훅 발송 시 비밀 키가 존재하면 올바른 서명과 타임스탬프 헤더를 실어 보낸다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint(secret = "my_secret")

        val headerSlot = slot<Map<String, String>>()
        every { httpClient.post(any(), capture(headerSlot), any()) } returns WebhookHttpResponse(200)

        service.deliverDue(1)

        val headers = headerSlot.captured
        assertThat(headers).containsKey("X-RealIllust-Timestamp")
        assertThat(headers).containsKey("X-RealIllust-Signature")
        assertThat(headers["X-RealIllust-Signature"]).startsWith("v1=")
        assertThat(headers["X-RealIllust-Delivery-Id"]).isEqualTo(delivery.publicId.toString())
    }

    @Test
    fun `웹훅 발송 시 비밀 키가 없으면 서명과 타임스탬프 헤더를 제외하고 보낸다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint(secret = null)

        val headerSlot = slot<Map<String, String>>()
        every { httpClient.post(any(), capture(headerSlot), any()) } returns WebhookHttpResponse(200)

        service.deliverDue(1)

        val headers = headerSlot.captured
        assertThat(headers).doesNotContainKey("X-RealIllust-Signature")
    }

    @Test
    fun `웹훅 발송 시 시도 기록이 정상적으로 webhook_attempts에 저장된다`() {
        val delivery = delivery(attempts = 0)
        every { webhookDeliveryDao.findDue(1, Instant.now(clock)) } returns listOf(delivery)
        every { endpointRepository.findById(1L) } returns endpoint()
        every { httpClient.post(any(), any(), any()) } returns WebhookHttpResponse(200, "Success body")

        val attemptSlot = slot<WebhookAttempt>()
        every { webhookAttemptRepository.save(capture(attemptSlot)) } answers { firstArg() }

        service.deliverDue(1)

        val attempt = attemptSlot.captured
        assertThat(attempt.webhookDeliveryId).isEqualTo(delivery.id)
        assertThat(attempt.attemptNumber).isEqualTo(1)
        assertThat(attempt.responseStatus).isEqualTo(200)
        assertThat(attempt.responseBodyExcerpt).isEqualTo("Success body")
        assertThat(attempt.errorType).isNull()
    }

    private fun endpoint(secret: String? = "secret"): WebhookEndpoint = WebhookEndpoint(
        publicId = UUID.randomUUID(),
        organizationId = 10L,
        url = "https://example.com/webhooks",
        secret = secret,
        enabled = true,
    )

    private fun delivery(attempts: Int): WebhookDelivery = WebhookDelivery(
        publicId = UUID.randomUUID(),
        endpointId = 1L,
        analysisId = 1L,
        eventType = WebhookEventType.ANALYSIS_EXPIRED.value,
        status = WebhookDeliveryStatus.PENDING,
        payload = objectMapper.readTree("""{"eventType":"analysis.expired"}"""),
        attempts = attempts,
        nextAttemptAt = Instant.now(clock),
    )

    private fun analysis(): Analysis = Analysis(
        publicId = UUID.randomUUID(),
        organizationId = 10L,
        apiKeyId = 20L,
        source = AnalysisSource.API,
        status = AnalysisStatus.EXPIRED,
        requestPayload = objectMapper.readTree("""{"input":{"kind":"test"}}"""),
    )
}

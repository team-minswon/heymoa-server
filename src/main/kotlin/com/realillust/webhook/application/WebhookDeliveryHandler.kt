package com.realillust.webhook.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.realillust.analysis.domain.Analysis
import com.realillust.webhook.domain.WebhookAttempt
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryPublicIdGenerator
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEventType
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*

@Component
class WebhookDeliveryHandler(
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryRepository: WebhookDeliveryRepository,
    private val deliveryPublicIdGenerator: WebhookDeliveryPublicIdGenerator,
    private val webhookHttpClient: WebhookHttpClient,
    private val webhookAttemptRepository: WebhookAttemptRepository,
    private val webhookDeliveryDao: WebhookDeliveryDao,
    private val properties: WebhookDeliveryProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) {
    @Transactional
    fun createForAnalysis(analysis: Analysis, eventType: WebhookEventType): Int {
        val now = Instant.now(clock)
        val deliveries = endpointRepository.findEnabledByOrganizationId(analysis.organizationId).map { endpoint ->
            WebhookDelivery(
                publicId = deliveryPublicIdGenerator.generate(),
                endpointId = endpoint.id,
                analysisId = analysis.id,
                eventType = eventType.value,
                status = WebhookDeliveryStatus.PENDING,
                payload = payloadFor(analysis, eventType),
                attempts = 0,
                nextAttemptAt = now,
            )
        }
        deliveryRepository.saveAll(deliveries)
        return deliveries.size
    }

    @Transactional
    fun deliverDue(limit: Int): Int {
        val now = Instant.now(clock)
        return webhookDeliveryDao.findDue(limit, now).onEach { delivery ->
            delivery.markDelivering(now, WORKER_ID)
            deliver(delivery)
        }.size
    }

    fun nextBackoff(attemptsAfterFailure: Int): Duration {
        val shift = (attemptsAfterFailure - 1).coerceAtLeast(0).coerceAtMost(30)
        val seconds = 1L shl shift
        return Duration.ofSeconds(seconds).coerceAtMost(properties.maxBackoff)
    }

    private fun deliver(delivery: WebhookDelivery) {
        val currentAttemptNumber = delivery.attempts + 1
        val startedAt = System.nanoTime()
        var statusCode: Int? = null
        var responseBody: String? = null
        var errorType: String? = null
        var errorMessage: String? = null

        val endpoint = endpointRepository.findById(delivery.endpointId)
        if (endpoint == null) {
            delivery.markAbandoned(null, "Webhook endpoint not found.")
            return
        }

        val payloadString = objectMapper.writeValueAsString(delivery.payload)
        val timestamp = Instant.now(clock).epochSecond

        val headers = mutableMapOf<String, String>()
        headers["X-RealIllust-Event-Id"] = "evt_" + UUID.randomUUID().toString().replace("-", "")
        headers["X-RealIllust-Delivery-Id"] = delivery.publicId.toString()
        headers["X-RealIllust-Timestamp"] = timestamp.toString()
        endpoint.secret?.let { secret ->
            headers["X-RealIllust-Signature"] = WebhookSigner.sign(secret, timestamp, payloadString)
        }

        try {
            val response = webhookHttpClient.post(endpoint.url, headers, payloadString)
            statusCode = response.statusCode
            responseBody = response.body
            handleResult(delivery, statusCode, null)
        } catch (e: WebhookHttpClientException) {
            statusCode = e.statusCode
            errorMessage = e.message
            val cause = e.cause
            if (cause is org.springframework.web.client.ResourceAccessException) {
                val rootCause = cause.cause
                if (rootCause is java.net.SocketTimeoutException ||
                    rootCause?.javaClass?.simpleName?.contains("Timeout") == true
                ) {
                    errorType = "TIMEOUT"
                } else {
                    errorType = "CONNECTION_FAILED"
                }
                errorMessage = cause.message
            } else if (cause is org.springframework.web.client.RestClientResponseException) {
                errorType = "HTTP_CLIENT_ERROR"
                responseBody = cause.responseBodyAsString
                errorMessage = cause.message
            } else {
                errorType = "UNKNOWN"
                errorMessage = e.message
            }
            handleResult(delivery, statusCode, errorMessage)
        } finally {
            val latencyMs = ((System.nanoTime() - startedAt) / 1_000_000).toInt()
            webhookAttemptRepository.save(
                WebhookAttempt(
                    webhookDeliveryId = delivery.id,
                    attemptNumber = currentAttemptNumber,
                    responseStatus = statusCode,
                    errorType = errorType,
                    responseBodyExcerpt = (responseBody ?: errorMessage)?.take(1024),
                    latencyMs = latencyMs,
                    createdAt = Instant.now(clock),
                ),
            )
        }
    }

    private fun handleResult(delivery: WebhookDelivery, statusCode: Int?, errorMessage: String?) {
        if (statusCode != null && statusCode in 200..299) {
            delivery.markSucceeded(statusCode)
            return
        }

        val shouldRetry = statusCode == null || statusCode == 408 || (statusCode in 500..599)
        val attemptsAfterFailure = delivery.attempts + 1
        if (shouldRetry && attemptsAfterFailure < properties.maxAttempts) {
            delivery.markRetry(Instant.now(clock).plus(nextBackoff(attemptsAfterFailure)), statusCode, errorMessage)
            return
        }

        delivery.markAbandoned(statusCode, errorMessage)
    }

    private fun payloadFor(analysis: Analysis, eventType: WebhookEventType): ObjectNode =
        objectMapper.createObjectNode().apply {
            put("eventType", eventType.value)
            put("analysisId", analysis.publicId.toString())
            put("status", analysis.status.name)
        }

    companion object {
        private const val WORKER_ID = "webhook-delivery-scheduler"
    }
}

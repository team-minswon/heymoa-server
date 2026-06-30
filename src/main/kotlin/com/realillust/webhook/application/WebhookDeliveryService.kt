package com.realillust.webhook.application

import com.realillust.analysis.domain.Analysis
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryPublicIdGenerator
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.domain.WebhookEventType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Service
class WebhookDeliveryService(
    private val endpointRepository: WebhookEndpointRepository,
    private val deliveryRepository: WebhookDeliveryRepository,
    private val deliveryPublicIdGenerator: WebhookDeliveryPublicIdGenerator,
    private val webhookHttpClient: WebhookHttpClient,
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
        return deliveryRepository.findDue(limit, now).onEach { delivery ->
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
        try {
            val endpoint = endpointRepository.findById(delivery.endpointId)
                ?: return delivery.markAbandoned(null, "Webhook endpoint not found.")
            val response = webhookHttpClient.post(
                endpoint.url,
                endpoint.secret,
                objectMapper.writeValueAsString(delivery.payload),
            )
            handleResult(delivery, response.statusCode, null)
        } catch (e: WebhookHttpClientException) {
            handleResult(delivery, e.statusCode, e.message)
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

package com.realillust.webhook.infra.persistence

import com.realillust.webhook.application.WebhookDeliveryRepository
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class WebhookDeliveryRepositoryImpl(private val webhookDeliveryJpaRepository: WebhookDeliveryJpaRepository) :
    WebhookDeliveryRepository {
    override fun save(delivery: WebhookDelivery): WebhookDelivery = webhookDeliveryJpaRepository.save(delivery)

    override fun saveAll(deliveries: List<WebhookDelivery>): List<WebhookDelivery> =
        webhookDeliveryJpaRepository.saveAll(deliveries)

    override fun findDue(limit: Int, now: Instant): List<WebhookDelivery> = webhookDeliveryJpaRepository
        .findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(WebhookDeliveryStatus.PENDING, now)
        .take(limit)
}

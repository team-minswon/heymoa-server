package com.heymoa.webhook.infra.persistence

import com.heymoa.webhook.application.WebhookDeliveryRepository
import com.heymoa.webhook.domain.WebhookDelivery
import org.springframework.stereotype.Repository

@Repository
class WebhookDeliveryRepositoryImpl(private val webhookDeliveryJpaRepository: WebhookDeliveryJpaRepository) :
    WebhookDeliveryRepository {
    override fun save(delivery: WebhookDelivery): WebhookDelivery = webhookDeliveryJpaRepository.save(delivery)

    override fun saveAll(deliveries: List<WebhookDelivery>): List<WebhookDelivery> =
        webhookDeliveryJpaRepository.saveAll(deliveries)
}

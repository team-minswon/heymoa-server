package com.heymoa.webhook.infra.persistence

import com.heymoa.webhook.domain.WebhookDelivery
import org.springframework.data.jpa.repository.JpaRepository

interface WebhookDeliveryJpaRepository : JpaRepository<WebhookDelivery, Long>

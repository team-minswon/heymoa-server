package com.realillust.webhook.infra.persistence

import com.realillust.webhook.domain.WebhookDelivery
import org.springframework.data.jpa.repository.JpaRepository

interface WebhookDeliveryJpaRepository : JpaRepository<WebhookDelivery, Long>

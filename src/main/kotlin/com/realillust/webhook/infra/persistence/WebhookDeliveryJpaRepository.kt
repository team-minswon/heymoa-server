package com.realillust.webhook.infra.persistence

import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface WebhookDeliveryJpaRepository : JpaRepository<WebhookDelivery, Long> {
    fun findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
        status: WebhookDeliveryStatus,
        nextAttemptAt: Instant,
    ): List<WebhookDelivery>
}

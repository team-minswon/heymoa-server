package com.realillust.webhook.infra.persistence

import com.realillust.webhook.domain.WebhookEndpoint
import org.springframework.data.jpa.repository.JpaRepository
import java.util.*

interface WebhookEndpointJpaRepository : JpaRepository<WebhookEndpoint, Long> {
    fun findAllByOrganizationIdOrderByCreatedAtDesc(organizationId: Long): List<WebhookEndpoint>
    fun findAllByOrganizationIdAndEnabledOrderByCreatedAtDesc(
        organizationId: Long,
        enabled: Boolean,
    ): List<WebhookEndpoint>

    fun findAllByOrganizationIdAndEnabledTrue(organizationId: Long): List<WebhookEndpoint>
    fun findByOrganizationIdAndPublicId(organizationId: Long, publicId: UUID): WebhookEndpoint?
}

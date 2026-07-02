package com.realillust.webhook.application

import com.realillust.webhook.domain.WebhookEndpoint
import java.util.*

interface WebhookEndpointRepository {
    fun save(endpoint: WebhookEndpoint): WebhookEndpoint
    fun findById(id: Long): WebhookEndpoint?
    fun findAllByOrganizationId(organizationId: Long): List<WebhookEndpoint>
    fun findAllByOrganizationIdAndEnabled(organizationId: Long, enabled: Boolean): List<WebhookEndpoint>
    fun findEnabledByOrganizationId(organizationId: Long): List<WebhookEndpoint>
    fun findByOrganizationIdAndPublicId(organizationId: Long, publicId: UUID): WebhookEndpoint?
    fun delete(endpoint: WebhookEndpoint)
}

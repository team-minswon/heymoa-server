package com.realillust.webhook.infra.persistence

import com.realillust.webhook.application.WebhookEndpointRepository
import com.realillust.webhook.domain.WebhookEndpoint
import org.springframework.stereotype.Repository
import java.util.*

@Repository
class WebhookEndpointRepositoryImpl(private val webhookEndpointJpaRepository: WebhookEndpointJpaRepository) :
    WebhookEndpointRepository {
    override fun save(endpoint: WebhookEndpoint): WebhookEndpoint = webhookEndpointJpaRepository.save(endpoint)

    override fun findById(id: Long): WebhookEndpoint? = webhookEndpointJpaRepository.findById(id).orElse(null)

    override fun findAllByOrganizationId(organizationId: Long): List<WebhookEndpoint> =
        webhookEndpointJpaRepository.findAllByOrganizationIdOrderByCreatedAtDesc(organizationId)

    override fun findAllByOrganizationIdAndEnabled(organizationId: Long, enabled: Boolean): List<WebhookEndpoint> =
        webhookEndpointJpaRepository.findAllByOrganizationIdAndEnabledOrderByCreatedAtDesc(
            organizationId = organizationId,
            enabled = enabled,
        )

    override fun findEnabledByOrganizationId(organizationId: Long): List<WebhookEndpoint> =
        webhookEndpointJpaRepository.findAllByOrganizationIdAndEnabledTrue(organizationId)

    override fun findByOrganizationIdAndPublicId(organizationId: Long, publicId: UUID): WebhookEndpoint? =
        webhookEndpointJpaRepository.findByOrganizationIdAndPublicId(organizationId, publicId)

    override fun delete(endpoint: WebhookEndpoint) {
        webhookEndpointJpaRepository.delete(endpoint)
    }
}

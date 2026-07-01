package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class DeleteWebhookEndpointService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookEndpointRepository: WebhookEndpointRepository,
) {
    @Transactional
    fun deleteWebhookEndpoint(userId: Long, organizationPublicId: String, endpointPublicId: UUID) {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val endpoint = webhookEndpointRepository.findByOrganizationIdAndPublicId(organization.id, endpointPublicId)
            ?: throw WebhookEndpointNotFoundException()
        webhookEndpointRepository.delete(endpoint)
    }
}

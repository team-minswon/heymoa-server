package com.heymoa.webhook.application

import com.heymoa.organization.application.OrganizationAccessHandler
import com.heymoa.webhook.application.exception.WebhookEndpointNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class DeleteWebhookEndpointService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookEndpointRepository: WebhookEndpointRepository,
) {
    @Transactional
    operator fun invoke(userId: Long, organizationPublicId: String, endpointPublicId: UUID) {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val endpoint = webhookEndpointRepository.findByOrganizationIdAndPublicId(organization.id, endpointPublicId)
            ?: throw WebhookEndpointNotFoundException()
        webhookEndpointRepository.delete(endpoint)
    }
}

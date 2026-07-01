package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.UpdateWebhookEndpointCommand
import com.realillust.webhook.application.dto.WebhookEndpointResult
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import com.realillust.webhook.domain.WebhookEndpoint
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateWebhookEndpointService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookEndpointRepository: WebhookEndpointRepository,
) {
    @Transactional
    fun updateWebhookEndpoint(command: UpdateWebhookEndpointCommand): WebhookEndpointResult {
        val organization = organizationAccessHandler.requireMember(
            userId = command.userId,
            organizationPublicId = command.organizationPublicId,
        )
        val endpoint = webhookEndpointRepository
            .findByOrganizationIdAndPublicId(organization.id, command.endpointPublicId)
            ?: throw WebhookEndpointNotFoundException()

        endpoint.update(command.url, command.enabled, command.secret)
        return webhookEndpointRepository.save(endpoint).toResult()
    }

    private fun WebhookEndpoint.toResult(): WebhookEndpointResult = WebhookEndpointResult(
        id = publicId.toString(),
        url = url,
        enabled = enabled,
        hasSecret = secret != null,
    )
}

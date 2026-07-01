package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.CreateWebhookEndpointCommand
import com.realillust.webhook.application.dto.WebhookEndpointResult
import com.realillust.webhook.domain.WebhookEndpoint
import com.realillust.webhook.domain.WebhookEndpointPublicIdGenerator
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWebhookEndpointService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookEndpointRepository: WebhookEndpointRepository,
    private val publicIdGenerator: WebhookEndpointPublicIdGenerator,
) {
    @Transactional
    fun createWebhookEndpoint(command: CreateWebhookEndpointCommand): WebhookEndpointResult {
        val organization = organizationAccessHandler.requireMember(
            userId = command.userId,
            organizationPublicId = command.organizationPublicId,
        )
        return webhookEndpointRepository.save(
            WebhookEndpoint(
                publicId = publicIdGenerator.generate(),
                organizationId = organization.id,
                url = command.url,
                secret = command.secret,
                enabled = command.enabled,
            ),
        ).toResult()
    }

    private fun WebhookEndpoint.toResult(): WebhookEndpointResult = WebhookEndpointResult(
        id = publicId.toString(),
        url = url,
        enabled = enabled,
        hasSecret = secret != null,
    )
}

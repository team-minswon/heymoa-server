package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.CreateWebhookEndpointCommand
import com.realillust.webhook.application.dto.UpdateWebhookEndpointCommand
import com.realillust.webhook.application.dto.WebhookEndpointResult
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import com.realillust.webhook.domain.WebhookEndpoint
import com.realillust.webhook.domain.WebhookEndpointPublicIdGenerator
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class WebhookEndpointService(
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

    @Transactional(readOnly = true)
    fun getWebhookEndpoints(userId: Long, organizationPublicId: String): List<WebhookEndpointResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        return webhookEndpointRepository.findAllByOrganizationId(organization.id).map { it.toResult() }
    }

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

    private fun WebhookEndpoint.toResult(): WebhookEndpointResult = WebhookEndpointResult(
        id = publicId.toString(),
        url = url,
        enabled = enabled,
        hasSecret = secret != null,
    )
}

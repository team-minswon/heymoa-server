package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationService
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
    private val organizationService: OrganizationService,
    private val webhookEndpointRepository: WebhookEndpointRepository,
    private val publicIdGenerator: WebhookEndpointPublicIdGenerator,
) {
    @Transactional
    fun create(command: CreateWebhookEndpointCommand): WebhookEndpointResult {
        val organization = organizationService.requireMember(command.userId, command.organizationPublicId)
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
    fun list(userId: Long, organizationPublicId: String): List<WebhookEndpointResult> {
        val organization = organizationService.requireMember(userId, organizationPublicId)
        return webhookEndpointRepository.findAllByOrganizationId(organization.id).map { it.toResult() }
    }

    @Transactional
    fun update(command: UpdateWebhookEndpointCommand): WebhookEndpointResult {
        val organization = organizationService.requireMember(command.userId, command.organizationPublicId)
        val endpoint = webhookEndpointRepository
            .findByOrganizationIdAndPublicId(organization.id, command.endpointPublicId)
            ?: throw WebhookEndpointNotFoundException()

        endpoint.update(command.url, command.enabled, command.secret)
        return webhookEndpointRepository.save(endpoint).toResult()
    }

    @Transactional
    fun delete(userId: Long, organizationPublicId: String, endpointPublicId: UUID) {
        val organization = organizationService.requireMember(userId, organizationPublicId)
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

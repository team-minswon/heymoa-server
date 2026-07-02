package com.realillust.webhook.application

import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.WebhookEndpointResult
import com.realillust.webhook.domain.WebhookEndpoint
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWebhookEndpointsService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookEndpointRepository: WebhookEndpointRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        enabled: Boolean? = null,
    ): List<WebhookEndpointResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val endpoints = if (enabled == null) {
            webhookEndpointRepository.findAllByOrganizationId(organization.id)
        } else {
            webhookEndpointRepository.findAllByOrganizationIdAndEnabled(organization.id, enabled)
        }

        return endpoints.map { it.toResult() }
    }

    private fun WebhookEndpoint.toResult(): WebhookEndpointResult = WebhookEndpointResult(
        id = publicId.toString(),
        url = url,
        enabled = enabled,
        hasSecret = secret != null,
    )
}

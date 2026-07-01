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
    fun getWebhookEndpoints(userId: Long, organizationPublicId: String): List<WebhookEndpointResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        return webhookEndpointRepository.findAllByOrganizationId(organization.id).map { it.toResult() }
    }

    private fun WebhookEndpoint.toResult(): WebhookEndpointResult = WebhookEndpointResult(
        id = publicId.toString(),
        url = url,
        enabled = enabled,
        hasSecret = secret != null,
    )
}

package com.heymoa.webhook.presentation.api.dto

import com.heymoa.common.presentation.api.dto.PageParams
import com.heymoa.webhook.application.dto.WebhookDeliveryFilter
import com.heymoa.webhook.application.exception.WebhookDeliveryInvalidFilterException
import com.heymoa.webhook.domain.WebhookDeliveryStatus

data class GetWebhookDeliveriesParams(
    val limit: Int = PageParams.DEFAULT_LIMIT,
    val cursor: Long? = null,
    val status: String? = null,
    val eventType: String? = null,
    val endpointId: Long? = null,
) {
    fun pageParams(): PageParams = PageParams(limit = limit, cursor = cursor)

    fun toFilter(): WebhookDeliveryFilter = WebhookDeliveryFilter(
        status = parseStatus(),
        eventType = eventType?.trim()?.takeIf { it.isNotEmpty() },
        endpointId = endpointId,
    )

    private fun parseStatus(): WebhookDeliveryStatus? {
        val value = status?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { WebhookDeliveryStatus.valueOf(value.uppercase()) }
            .getOrElse { throw WebhookDeliveryInvalidFilterException() }
    }
}

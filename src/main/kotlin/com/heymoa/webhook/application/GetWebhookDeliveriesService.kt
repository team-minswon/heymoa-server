package com.heymoa.webhook.application

import com.heymoa.common.application.pagination.PageResult
import com.heymoa.organization.application.OrganizationAccessHandler
import com.heymoa.webhook.application.dto.WebhookDeliveryFilter
import com.heymoa.webhook.application.dto.WebhookDeliveryListItemResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWebhookDeliveriesService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookQueryDao: WebhookQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        filter: WebhookDeliveryFilter,
        cursor: Long?,
        limit: Int,
    ): PageResult<WebhookDeliveryListItemResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val items = webhookQueryDao.findDeliveryListItems(
            organizationId = organization.id,
            filter = filter,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )

        return PageResult.from(items, limit) { it.cursorId }
    }
}

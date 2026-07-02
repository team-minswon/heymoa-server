package com.realillust.webhook.application

import com.realillust.common.application.pagination.PageResult
import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class GetWebhookAttemptsService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookQueryDao: WebhookQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        deliveryId: UUID,
        cursor: Long?,
        limit: Int,
    ): PageResult<WebhookAttemptListItemResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val items = webhookQueryDao.findAttemptListItems(
            organizationId = organization.id,
            deliveryPublicId = deliveryId,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )

        return PageResult.from(items, limit) { it.cursorId }
    }
}

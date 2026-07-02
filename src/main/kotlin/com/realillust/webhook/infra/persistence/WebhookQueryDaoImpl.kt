package com.realillust.webhook.infra.persistence

import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.webhook.application.WebhookQueryDao
import com.realillust.webhook.application.dto.QWebhookAttemptListItemResult
import com.realillust.webhook.application.dto.QWebhookDeliveryListItemResult
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import com.realillust.webhook.domain.QWebhookAttempt.Companion.webhookAttempt
import com.realillust.webhook.domain.QWebhookDelivery.Companion.webhookDelivery
import com.realillust.webhook.domain.QWebhookEndpoint.Companion.webhookEndpoint
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class WebhookQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WebhookQueryDao {
    override fun findDeliveryListItems(
        organizationId: Long,
        filter: WebhookDeliveryFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<WebhookDeliveryListItemResult> {
        val where = BooleanBuilder()
            .and(webhookEndpoint.organizationId.eq(organizationId))

        cursor?.let { where.and(webhookDelivery.id.lt(it)) }
        filter.status?.let { where.and(webhookDelivery.status.eq(it)) }
        filter.eventType?.let { where.and(webhookDelivery.eventType.eq(it)) }
        filter.endpointId?.let { where.and(webhookDelivery.endpointId.eq(it)) }

        return queryFactory
            .select(
                QWebhookDeliveryListItemResult(
                    webhookDelivery.id,
                    webhookDelivery.publicId,
                    webhookDelivery.endpointId,
                    webhookDelivery.analysisId,
                    webhookDelivery.eventType,
                    webhookDelivery.status,
                    webhookDelivery.attempts,
                    webhookDelivery.nextAttemptAt,
                    webhookDelivery.lastStatusCode,
                    webhookDelivery.lastErrorMessage,
                    webhookDelivery.createdAt,
                ),
            )
            .from(webhookDelivery)
            .join(webhookEndpoint).on(webhookEndpoint.id.eq(webhookDelivery.endpointId))
            .where(where)
            .orderBy(webhookDelivery.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }

    override fun findAttemptListItems(
        organizationId: Long,
        deliveryPublicId: UUID,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<WebhookAttemptListItemResult> {
        val where = BooleanBuilder()
            .and(webhookEndpoint.organizationId.eq(organizationId))
            .and(webhookDelivery.publicId.eq(deliveryPublicId))

        cursor?.let { where.and(webhookAttempt.id.lt(it)) }

        return queryFactory
            .select(
                QWebhookAttemptListItemResult(
                    webhookAttempt.id,
                    webhookAttempt.attemptNumber,
                    webhookAttempt.responseStatus,
                    webhookAttempt.errorType,
                    webhookAttempt.responseBodyExcerpt,
                    webhookAttempt.latencyMs,
                    webhookAttempt.createdAt,
                ),
            )
            .from(webhookAttempt)
            .join(webhookDelivery).on(webhookDelivery.id.eq(webhookAttempt.webhookDeliveryId))
            .join(webhookEndpoint).on(webhookEndpoint.id.eq(webhookDelivery.endpointId))
            .where(where)
            .orderBy(webhookAttempt.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }
}

package com.realillust.webhook.infra.persistence

import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.webhook.application.WebhookDeliveryDao
import com.realillust.webhook.domain.QWebhookDelivery.Companion.webhookDelivery
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class WebhookDeliveryDaoImpl(private val queryFactory: JPAQueryFactory) : WebhookDeliveryDao {
    override fun findDue(limit: Int, now: Instant): List<WebhookDelivery> = queryFactory
        .selectFrom(webhookDelivery)
        .where(
            webhookDelivery.status.eq(WebhookDeliveryStatus.PENDING)
                .and(webhookDelivery.nextAttemptAt.loe(now)),
        )
        .orderBy(webhookDelivery.nextAttemptAt.asc())
        .limit(limit.toLong())
        .setLockMode(LockModeType.PESSIMISTIC_WRITE)
        .setHint("jakarta.persistence.lock.timeout", -2)
        .fetch()
}

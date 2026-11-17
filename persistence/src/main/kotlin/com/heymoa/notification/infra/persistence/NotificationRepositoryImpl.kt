package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import io.hypersistence.tsid.TSID
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant

@Repository
class NotificationRepositoryImpl(
    private val notificationJpaRepository: NotificationJpaRepository,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : NotificationRepository {
    override fun save(notification: Notification): Notification {
        val entity = notification.id
            ?.let { id -> requireNotNull(notificationJpaRepository.findByIdOrNull(id)) { "알림이 없습니다: id=$id" } }
            ?.also { it.reflect(notification) }
            ?: NotificationEntity.from(notification)
        return notificationJpaRepository.save(entity).toDomain()
    }

    override fun insertIfAbsent(notification: Notification): String? {
        val id = TSID.Factory.getTsid().toString()
        val inserted = notificationJpaRepository.insertIfAbsent(
            id = id,
            userId = notification.userId,
            type = notification.type,
            resourceId = notification.resourceId,
            payload = notification.payload?.let(objectMapper::writeValueAsString),
            dedupeKey = notification.dedupeKey,
            now = clock.instant(),
        )
        return id.takeIf { inserted > 0 }
    }

    override fun findById(id: String): Notification? = notificationJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): Notification? =
        notificationJpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun markAllRead(userId: String, upTo: Instant, now: Instant): Int =
        notificationJpaRepository.markAllRead(userId, upTo, now)
}

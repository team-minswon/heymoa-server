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
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `findByIdForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     */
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

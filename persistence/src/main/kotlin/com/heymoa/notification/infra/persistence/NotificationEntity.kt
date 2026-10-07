package com.heymoa.notification.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationType
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 알림의 JPA 매핑이다. 규칙은 도메인 모델 [Notification] 이 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "notifications")
class NotificationEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false, updatable = false)
    val type: NotificationType,
    @Column(length = 13, nullable = false, updatable = false)
    val resourceId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column
    var readAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
    fun reflect(notification: Notification) {
        readAt = notification.readAt
    }

    fun toDomain(): Notification = Notification.restore(
        id = requireNotNull(id) { "저장되지 않은 알림 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        type = type,
        resourceId = resourceId,
        readAt = readAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(notification: Notification): NotificationEntity =
            NotificationEntity(notification.userId, notification.type, notification.resourceId)
                .also { it.reflect(notification) }
    }
}

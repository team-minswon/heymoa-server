package com.heymoa.notification.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.notification.domain.Notification
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/**
 * 알림의 JPA 매핑이다. 규칙은 도메인 모델 [Notification] 이 갖고, 여기는 열과 id 부여만 안다.
 *
 * [type] 을 `@Enumerated` 로 읽지 않는다(APP-1332). enum 으로 읽으면 이 판이 모르는 종류의 행을 불러오는 순간 변환에 실패해
 * 단일 조회·읽음 처리가 500 이 된다 — 롤링 배포 중 옛 인스턴스, 새 종류 행이 생긴 뒤 되돌린 판이 그렇다.
 */
@Entity
@Table(name = "notifications")
class NotificationEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Column(length = 30, nullable = false, updatable = false)
    val type: String,
    @Column(length = 13, nullable = false, updatable = false)
    val resourceId: String,
    /** 매핑은 [com.heymoa.outbox.infra.persistence.OutboxEventEntity] 와 같은 Hibernate 네이티브 JSON 이다(Jackson 3). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", updatable = false)
    val payload: Map<String, Any?>?,
    @Column(length = 100, updatable = false)
    val dedupeKey: String?,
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
        payload = payload,
        dedupeKey = dedupeKey,
        readAt = readAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(notification: Notification): NotificationEntity = NotificationEntity(
            notification.userId,
            notification.type,
            notification.resourceId,
            notification.payload,
            notification.dedupeKey,
        )
            .also { it.reflect(notification) }
    }
}

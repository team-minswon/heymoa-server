package com.heymoa.outbox.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

@Entity
@Table(name = "outbox_events")
class OutboxEventEntity private constructor(
    @Column(nullable = false, updatable = false)
    val eventType: String,
    @Column(updatable = false)
    val groupKey: String?,
    @Column(nullable = false, updatable = false)
    val aggregateId: String,
    /** hypersistence 의 `JsonType` 은 Jackson 2 에 묶여 Jackson 3 에서 `EntityManagerFactory` 가 안 뜹니다. Hibernate 네이티브 매핑을 씁니다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val payload: Map<String, Any?>,
    now: Instant,
) : AuditableJpaEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: OutboxEventStatus = OutboxEventStatus.PENDING
        protected set

    @Column(nullable = false)
    var retryCount: Int = 0
        protected set

    @Column
    var lastError: String? = null
        protected set

    @Column(nullable = false)
    var nextAttemptAt: Instant = now
        protected set

    @Column
    var publishedAt: Instant? = null
        protected set

    fun reflect(event: OutboxEvent) {
        status = event.status
        retryCount = event.retryCount
        lastError = event.lastError
        nextAttemptAt = event.nextAttemptAt
        publishedAt = event.publishedAt
    }

    fun toDomain(): OutboxEvent = OutboxEvent.restore(
        id = requireNotNull(id) { "저장되지 않은 아웃박스 엔티티는 도메인 모델로 옮길 수 없습니다" },
        eventType = eventType,
        groupKey = groupKey,
        aggregateId = aggregateId,
        payload = payload,
        status = status,
        retryCount = retryCount,
        lastError = lastError,
        nextAttemptAt = nextAttemptAt,
        publishedAt = publishedAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(event: OutboxEvent): OutboxEventEntity =
            OutboxEventEntity(event.eventType, event.groupKey, event.aggregateId, event.payload, event.nextAttemptAt)
                .also { it.reflect(event) }
    }
}

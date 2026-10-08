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

/**
 * 발행할 메시지 하나의 JPA 매핑이다. 규칙(재시도·백오프·격리)은 도메인 모델 [OutboxEvent] 이 갖는다.
 *
 * [id] 는 DB 시퀀스(IDENTITY)라 INSERT 때 채워지고, 도메인 모델은 `toDomain()` 으로 받는다.
 * `SKIP LOCKED` 집기는 [OutboxEventJpaRepository] 의 네이티브 쿼리가 맡는다.
 */
@Entity
@Table(name = "outbox_events")
class OutboxEventEntity private constructor(
    @Column(nullable = false, updatable = false)
    val eventType: String,
    @Column(updatable = false)
    val groupKey: String?,
    @Column(nullable = false, updatable = false)
    val aggregateId: String,
    /**
     * 매핑이 hypersistence 의 `JsonType` 이 아닌 이유 -- 그것은 Jackson 2 에 묶여 있어
     * Jackson 3 에서 `EntityManagerFactory` 자체가 안 뜬다. 이 저장소가 다른 곳에서 이미
     * 쓰는 Hibernate 네이티브 매핑이다.
     */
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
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

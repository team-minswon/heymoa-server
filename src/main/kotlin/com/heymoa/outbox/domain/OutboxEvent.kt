package com.heymoa.outbox.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 발행할 메시지 하나. **비즈니스 커밋과 같은 트랜잭션에 적히는 것**이 이 표의 전부다 --
 * 커밋과 발행을 원자적으로 묶을 수 없으니 발행 의도를 행으로 남긴다.
 *
 * 본문 열이 없다. 받는 쪽이 [eventType] 과 [aggregateId] 로 행을 찾아 입력을 스스로 읽는다.
 *
 * [id] 가 그대로 FIFO 의 `MessageDeduplicationId` 다. poller 가 보내고 표시하기 전에 죽어
 * 같은 행을 다시 보내도 5분 창 안이면 SQS 가 거른다.
 */
@Entity
@Table(name = "outbox_events")
class OutboxEvent private constructor(
    @Enumerated(EnumType.STRING)
    @Column(length = 48, nullable = false, updatable = false)
    val eventType: OutboxEventType,
    /** FIFO 의 `MessageGroupId`. 직렬화 단위이고 처리 대상([aggregateId])과 다른 값이다. */
    @Column(length = 13, updatable = false)
    val groupKey: String?,
    @Column(length = 13, nullable = false, updatable = false)
    val aggregateId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false)
    var attempts: Int = 0
        protected set

    @Column(columnDefinition = "TEXT")
    var lastError: String? = null
        protected set

    @Column
    var publishedAt: Instant? = null
        protected set

    fun markPublished(at: Instant) {
        publishedAt = at
        lastError = null
    }

    /**
     * @param reason 예외 **이름**처럼 안전한 단서만 받는다. 예외 메시지를 그대로 넣지 않는다 --
     *   외부 응답 원문이 섞여 들어와 그대로 DB 에 남는다.
     */
    fun markFailed(reason: String?) {
        attempts += 1
        lastError = reason?.take(MAX_REASON_LENGTH)
    }

    companion object {
        private const val MAX_REASON_LENGTH = 200

        fun of(eventType: OutboxEventType, aggregateId: String, groupKey: String? = null) =
            OutboxEvent(eventType, groupKey, aggregateId)
    }
}

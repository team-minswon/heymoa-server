package com.heymoa.outbox.domain

import java.time.Duration
import java.time.Instant

/** [id] 가 그대로 FIFO 의 `MessageDeduplicationId` 라, 같은 행을 다시 보내도 5분 창 안이면 SQS 가 거릅니다. */
class OutboxEvent private constructor(
    val id: Long?,
    val eventType: String,
    val groupKey: String?,
    val aggregateId: String,
    val payload: Map<String, Any?>,
    status: OutboxEventStatus,
    retryCount: Int,
    lastError: String?,
    nextAttemptAt: Instant,
    publishedAt: Instant?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var status: OutboxEventStatus = status
        private set

    var retryCount: Int = retryCount
        private set

    var lastError: String? = lastError
        private set

    var nextAttemptAt: Instant = nextAttemptAt
        private set

    var publishedAt: Instant? = publishedAt
        private set

    fun markPublished(at: Instant) {
        status = OutboxEventStatus.PUBLISHED
        publishedAt = at
        lastError = null
    }

    fun deferUntil(at: Instant) {
        nextAttemptAt = at
    }

    fun markFailed(reason: String?, now: Instant) {
        retryCount += 1
        lastError = reason?.take(MAX_REASON_LENGTH)
        if (retryCount >= MAX_RETRY) {
            status = OutboxEventStatus.FAILED
            return
        }
        nextAttemptAt = now.plus(backoff(retryCount))
    }

    companion object {
        private const val MAX_REASON_LENGTH = 200

        const val MAX_RETRY = 10

        private val BASE_BACKOFF: Duration = Duration.ofSeconds(10)
        private val MAX_BACKOFF: Duration = Duration.ofMinutes(10)

        private fun backoff(retryCount: Int): Duration =
            minOf(BASE_BACKOFF.multipliedBy(1L shl (retryCount - 1)), MAX_BACKOFF)

        fun of(
            eventType: String,
            aggregateId: String,
            groupKey: String? = null,
            payload: Map<String, Any?>,
            now: Instant,
        ) = OutboxEvent(
            id = null,
            eventType = eventType,
            groupKey = groupKey,
            aggregateId = aggregateId,
            payload = payload,
            status = OutboxEventStatus.PENDING,
            retryCount = 0,
            lastError = null,
            nextAttemptAt = now,
            publishedAt = null,
            createdAt = null,
            updatedAt = null,
        )

        fun restore(
            id: Long,
            eventType: String,
            groupKey: String?,
            aggregateId: String,
            payload: Map<String, Any?>,
            status: OutboxEventStatus,
            retryCount: Int,
            lastError: String?,
            nextAttemptAt: Instant,
            publishedAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
        ) = OutboxEvent(
            id, eventType, groupKey, aggregateId, payload, status, retryCount, lastError, nextAttemptAt,
            publishedAt, createdAt, updatedAt,
        )
    }
}

package com.heymoa.outbox.domain

import java.time.Duration
import java.time.Instant

/**
 * 발행할 메시지 하나. **비즈니스 커밋과 같은 트랜잭션에 적히는 것**이 이 표의 전부다 --
 * 커밋과 발행을 원자적으로 묶을 수 없으니 발행 의도를 행으로 남긴다.
 *
 * [eventType] 이 enum 이 아니라 문자열인 것은 **이 표가 가로지르는 것**이기 때문이다. 공용
 * enum 을 두면 모든 도메인이 거기에 자기 이벤트를 등록하러 오고, 의존이 거꾸로 흐른다.
 * 값 집합은 각 도메인이 자기 enum 으로 들고 `name` 을 넘긴다.
 *
 * [id] 가 그대로 FIFO 의 `MessageDeduplicationId` 다. poller 가 보내고 표시하기 전에 죽어
 * 같은 행을 다시 보내도 5분 창 안이면 SQS 가 거른다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-948). [id](일련 번호)와 감사 시각은 **저장 전에는 null** 이고 저장소의 `save` 가
 * 돌려준 인스턴스에 채워진다. 바꾼 뒤에는 `save` 를 명시해야 반영된다.
 */
class OutboxEvent private constructor(
    val id: Long?,
    val eventType: String,
    /** FIFO 의 `MessageGroupId`. 직렬화 단위이고 처리 대상([aggregateId])과 다른 값이다. */
    val groupKey: String?,
    val aggregateId: String,
    /** 보낼 본문. **식별자만 싣는다** -- 2KB 를 넘기면 DB 가 거부한다. */
    val payload: Map<String, Any?>,
    status: OutboxEventStatus,
    retryCount: Int,
    lastError: String?,
    /**
     * poller 가 **이 값으로 정렬한다.** 그래서 만들 때부터 실제 시각이어야 한다 -- 상수를
     * 넣으면 백오프로 밀린 행이 그 뒤에 들어온 신규 행에 영원히 추월당한다.
     */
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

    /**
     * 다음 시도를 뒤로 민다. **재시도로 안 센다** -- 이 인스턴스가 그 이벤트를 모를 뿐이고
     * (배포 중 옛 인스턴스가 새 이벤트를 만난다) 잘못된 행이 아니다.
     */
    fun deferUntil(at: Instant) {
        nextAttemptAt = at
    }

    /**
     * 상한을 넘기면 [OutboxEventStatus.FAILED] 로 격리한다. 그 전까지는 지수 백오프로 미룬다 --
     * **백오프 없이 상한만 두면 외부가 잠깐 흔들려도 멀쩡한 행이 전부 주차된다.**
     *
     * @param reason 예외 **이름**처럼 안전한 단서만 받는다. 예외 메시지를 그대로 넣지 않는다 --
     *   외부 응답 원문이 섞여 들어와 그대로 DB 에 남는다.
     * @param retryable 다시 시도할 값이 있나. `false` 면 상한과 무관하게 곧바로 격리한다.
     */
    fun markFailed(reason: String?, now: Instant) {
        retryCount += 1
        lastError = reason?.take(MAX_REASON_LENGTH)
        // 다시 시도할 값이 없으면 상한을 기다리지 않는다. 여섯 시간을 태워도 답이 같다
        if (retryCount >= MAX_RETRY) {
            status = OutboxEventStatus.FAILED
            return
        }
        nextAttemptAt = now.plus(backoff(retryCount))
    }

    companion object {
        private const val MAX_REASON_LENGTH = 200

        /**
         * 시도 열 번이면 첫 실패로부터 40분쯤이다(백오프 상한은 일곱 번째, 10분쯤에 닿는다).
         * 그만큼 못 보냈으면 일시 장애가 아니라 사람이 볼 것이다.
         */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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

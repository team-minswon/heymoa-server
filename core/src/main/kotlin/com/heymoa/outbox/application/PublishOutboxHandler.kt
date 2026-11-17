package com.heymoa.outbox.application

import com.heymoa.outbox.application.exception.OutboxSendTimeoutException
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.domain.OutboxEventStatus
import com.heymoa.shared.infra.OutboxMetrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Component
class PublishOutboxHandler(
    private val repository: OutboxEventRepository,
    dispatchers: List<OutboxDispatcher>,
    queueRoutes: List<OutboxQueueRoutes>,
    private val clock: Clock,
    private val metrics: OutboxMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val byType: Map<String, OutboxDispatcher> = (dispatchers + queueRoutes.flatMap { it.dispatchers })
        .groupBy { it.eventType }
        .also { grouped ->
            val duplicated = grouped.filterValues { it.size > 1 }
            require(duplicated.isEmpty()) {
                val detail = duplicated.map { (type, ds) -> "$type=${ds.map { d -> d.javaClass.simpleName }}" }
                "아웃박스 디스패처의 eventType 이 겹칩니다: $detail"
            }
        }
        .mapValues { (_, ds) -> ds.single() }
        .also { metrics.prime(it.keys) }

    /** 한 트랜잭션에 한 건입니다. 집기와 내보내기가 같은 트랜잭션이어야 `SKIP LOCKED` 잠금이 내보내는 동안 유지됩니다. */
    @Transactional
    fun publishNext(): Boolean {
        val now = clock.instant()
        val event = repository.claimPending(now, 1).firstOrNull() ?: return false
        publish(event, now)
        return true
    }

    @Transactional
    fun publishById(id: Long): Boolean {
        val now = clock.instant()
        val event = repository.claimPendingById(id, now) ?: return false
        publish(event, now)
        return true
    }

    fun observeOldestPending() {
        metrics.oldestPending(repository.findOldestOverdueSince(clock.instant()))
        metrics.failedRows(repository.countFailedByEventType())
    }

    private fun publish(event: OutboxEvent, now: Instant) {
        val dispatcher = byType[event.eventType]
        if (dispatcher == null) {
            event.deferUntil(now.plus(UNKNOWN_EVENT_BACKOFF))
            repository.save(event)
            log.warn("아웃박스 발행 건너뜀: eventId={}, eventType={}, reason=no_dispatcher", event.id, event.eventType)
            return
        }

        val startedAt = System.nanoTime()
        try {
            dispatcher.dispatch(event)
            metrics.published(event.eventType, elapsedSince(startedAt), retried = event.retryCount > 0)
            event.markPublished(now)
        } catch (e: Exception) {
            metrics.failed(event.eventType, elapsedSince(startedAt), timedOut = e is OutboxSendTimeoutException)
            // 예외를 통째로 남기지 않습니다. SES 거부 메시지에 수신자 주소가 들어오듯 무엇을 안고 오는지 모릅니다
            event.markFailed(e.javaClass.simpleName, now)
            if (event.status == OutboxEventStatus.FAILED) {
                log.error(
                    "아웃박스 이벤트 격리 완료: eventId={}, eventType={}, attempt={}, exception={}",
                    event.id,
                    event.eventType,
                    event.retryCount,
                    e.javaClass.simpleName,
                )
            } else {
                log.warn(
                    "아웃박스 발행 실패: eventId={}, eventType={}, attempt={}, nextAttemptAt={}, exception={}",
                    event.id,
                    event.eventType,
                    event.retryCount,
                    event.nextAttemptAt,
                    e.javaClass.simpleName,
                )
            }
        }
        repository.save(event)
    }

    private fun elapsedSince(startedAt: Long) = Duration.ofNanos(System.nanoTime() - startedAt)

    private companion object {
        val UNKNOWN_EVENT_BACKOFF: Duration = Duration.ofMinutes(1)
    }
}

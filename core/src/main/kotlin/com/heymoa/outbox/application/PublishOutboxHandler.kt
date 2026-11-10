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

    /**
     * `eventType` 이 문자열이라 **둘이 같은 값을 선언해도 컴파일이 안 잡는다.** `associateBy`
     * 는 조용히 하나를 버리고, 그러면 한쪽 도메인의 발행이 영영 안 나간다. 기동에서 터뜨린다.
     * 큐로 그대로 넘기는 표([OutboxQueueRoutes])의 줄도 같은 자리에서 같이 본다.
     */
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

    /**
     * **한 트랜잭션에 한 건**이다. 집기와 내보내기가 같은 트랜잭션 안에 있어야 `SKIP LOCKED` 의
     * 잠금이 내보내는 동안 유지된다 -- 집고 나서 트랜잭션을 닫으면 그 사이 다른 인스턴스가
     * 같은 행을 집어 두 번 나간다.
     *
     * 배치로 묶지 않는 이유는 그 반대다. 여러 건을 한 트랜잭션에 묶으면 그 왕복 전부 동안
     * DB 커넥션 하나를 붙잡는다.
     *
     * @return 집은 것이 있으면 true
     */
    @Transactional
    fun publishNext(): Boolean {
        val now = clock.instant()
        val event = repository.claimPending(now, 1).firstOrNull() ?: return false
        publish(event, now)
        return true
    }

    /**
     * 커밋 직후 그 행만 보낸다 ([OutboxCommitKick]). poller 와 **같은 조건·같은 잠금**으로 집으므로
     * poller 가 쥐었거나 이미 나갔거나 아직 미룬 행은 `false` 로 조용히 끝난다.
     *
     * @return 집어서 시도했으면 true
     */
    @Transactional
    fun publishById(id: Long): Boolean {
        val now = clock.instant()
        val event = repository.claimPendingById(id, now) ?: return false
        publish(event, now)
        return true
    }

    /**
     * 나갔어야 하는데 아직 안 나간 행 중 가장 오래 밀린 것의 나이를 지표에 둔다. 발행 poller 가 주기마다 부른다 --
     * 지표를 내보내는 스레드가 DB 를 부르면 풀이 마를 때 그 스레드까지 선다.
     */
    fun observeOldestPending() {
        metrics.oldestPending(repository.findOldestOverdueSince(clock.instant()))
        metrics.failedRows(repository.countFailedByEventType())
    }

    private fun publish(event: OutboxEvent, now: Instant) {
        val dispatcher = byType[event.eventType]
        if (dispatcher == null) {
            // 배포 중에 옛 인스턴스가 모르는 이벤트를 만날 수 있다. **재시도로 세지 않는다** --
            // 잘못된 행이 아니라 이 인스턴스가 모를 뿐이고 새 인스턴스가 집으면 된다.
            // 미루기만 하고 뒤에 밀린 것들이 같이 막히지 않게 한다
            event.deferUntil(now.plus(UNKNOWN_EVENT_BACKOFF))
            repository.save(event)
            log.warn("아웃박스 발행 건너뜀: eventId={}, eventType={}, reason=no_dispatcher", event.id, event.eventType)
            return
        }

        val startedAt = System.nanoTime()
        try {
            dispatcher.dispatch(event)
            // 앞선 시도가 실패로 남은 행이다. 그 시도가 시한 초과였다면 실제로는 두 번 나갔을 수 있다
            metrics.published(event.eventType, elapsedSince(startedAt), retried = event.retryCount > 0)
            event.markPublished(now)
        } catch (e: Exception) {
            metrics.failed(event.eventType, elapsedSince(startedAt), timedOut = e is OutboxSendTimeoutException)
            // **롤백하지 않는다.** 롤백하면 retryCount 도 같이 날아가 실패가 안 남는다
            //
            // **예외를 통째로 안 남긴다.** 여기는 모든 도메인의 실패가 지나는 자리라 그 예외가
            // 무엇을 안고 오는지 모른다 -- SES 거부 메시지에 수신자 주소가 들어오는 것처럼.
            // 무엇이 터졌는지는 던진 디스패처가 자기 어휘로 남긴다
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
        // 모델은 영속 컨텍스트에 붙어 있지 않아 변경 감지로 반영되지 않는다. 발행·실패 표시를 명시로 쓴다
        repository.save(event)
    }

    private fun elapsedSince(startedAt: Long) = Duration.ofNanos(System.nanoTime() - startedAt)

    private companion object {
        val UNKNOWN_EVENT_BACKOFF: Duration = Duration.ofMinutes(1)
    }
}

package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEventType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class PublishOutboxHandler(
    private val repository: OutboxEventRepository,
    dispatchers: List<OutboxDispatcher>,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val byType: Map<OutboxEventType, OutboxDispatcher> = dispatchers.associateBy { it.eventType }

    /**
     * **한 트랜잭션에 한 건**이다. 집기와 내보내기가 같은 트랜잭션 안에 있어야 `SKIP LOCKED` 의
     * 잠금이 내보내는 동안 유지된다 -- 집고 나서 트랜잭션을 닫으면 그 사이 다른 인스턴스가
     * 같은 행을 집어 두 번 나간다.
     *
     * 배치로 묶지 않는 이유는 그 반대다. 100건을 한 트랜잭션에 묶으면 외부 왕복 100번 동안
     * DB 커넥션 하나를 붙잡는다.
     *
     * @return 집은 것이 있으면 true
     */
    @Transactional
    fun publishNext(): Boolean {
        val event = repository.claimPending(clock.instant(), 1).firstOrNull() ?: return false
        val dispatcher = byType[event.eventType]
        if (dispatcher == null) {
            // 배포 중에 옛 인스턴스가 모르는 이벤트를 만날 수 있다. 남겨 두면 새 인스턴스가 집는다
            log.warn("아웃박스 디스패처 없음: id={}, eventType={}", event.id, event.eventType)
            return false
        }
        try {
            dispatcher.dispatch(event)
            event.markPublished(clock.instant())
        } catch (e: Exception) {
            // **롤백하지 않는다.** 롤백하면 attempts 도 같이 날아가 실패가 안 남는다
            //
            // **예외를 통째로 안 남긴다.** 여기는 모든 도메인의 실패가 지나는 자리라 그 예외가
            // 무엇을 안고 오는지 모른다 -- SES 거부 메시지에 수신자 주소가 들어오는 것처럼.
            // 무엇이 터졌는지는 던진 디스패처가 자기 어휘로 남긴다
            event.markFailed(e.javaClass.simpleName)
            if (event.attempts >= WARN_AFTER) {
                log.warn(
                    "아웃박스 발행이 거듭 실패한다: id={}, eventType={}, attempts={}, exception={}",
                    event.id,
                    event.eventType,
                    event.attempts,
                    e.javaClass.simpleName,
                )
            } else {
                log.info(
                    "아웃박스 발행 실패, 재시도 예정: id={}, attempts={}, exception={}",
                    event.id,
                    event.attempts,
                    e.javaClass.simpleName,
                )
            }
        }
        return true
    }

    private companion object {
        const val WARN_AFTER = 5
    }
}

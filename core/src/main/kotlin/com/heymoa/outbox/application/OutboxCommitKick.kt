package com.heymoa.outbox.application

import com.heymoa.shared.infra.OUTBOX_KICK_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 요청 스레드에서 보내지 않습니다. AFTER_COMMIT 콜백은 커밋한 스레드에서 돌고 그 트랜잭션의 커넥션이 아직 풀로 돌아가지 않았습니다. */
@Component
@ConditionalOnProperty("outbox.kick.enabled", havingValue = "true", matchIfMissing = true)
class OutboxCommitKick(private val handler: PublishOutboxHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Async(OUTBOX_KICK_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun kick(saved: OutboxEventSaved) {
        try {
            handler.publishById(saved.id)
        } catch (e: Exception) {
            log.warn("아웃박스 즉시 발행 실패: eventId={}, exception={}", saved.id, e.javaClass.simpleName)
        }
    }
}

package com.heymoa.outbox.application

import com.heymoa.outbox.infra.OutboxKickExecutorConfig.Companion.OUTBOX_KICK_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 커밋된 아웃박스 행을 poller 주기를 기다리지 않고 한 번 더 시도한다.
 *
 * **poller 가 정본이고 이것은 지름길이다.** 시도를 잃어도(풀이 가득 참, 프로세스 종료, 집지 못함)
 * 행이 `PENDING` 으로 남아 poller 가 보낸다.
 *
 * **요청 스레드에서 보내지 않는다.** AFTER_COMMIT 콜백은 커밋한 스레드에서 돌고, 그때 그 트랜잭션의
 * 커넥션이 아직 풀로 돌아가지 않았다. 여기서 외부 왕복을 하면 응답이 늦어지고 새 트랜잭션이 커넥션을
 * 하나 더 쓴다. `@Async` 가 일을 전용 풀로 넘기므로 이 스레드에는 트랜잭션이 없고, 아래 `publishById`
 * 의 `@Transactional` 이 새 트랜잭션을 연다(`REQUIRES_NEW` 가 필요 없다).
 *
 * `outbox.kick.enabled` 가 `false` 면 빈이 뜨지 않는다. 검사는 발행을 `OutboxDrain` 이 결정적으로 비우게
 * 하려고 끈다.
 */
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
            // `@Async` 의 기본 예외 처리는 메시지에 id 가 없다. 집는 쿼리가 막히는 정도이고 행은 PENDING 이라 poller 가 보낸다
            log.warn("아웃박스 즉시 발행 실패, poller 가 보낸다: id={}, exception={}", saved.id, e.javaClass.simpleName)
        }
    }
}

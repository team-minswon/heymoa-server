package com.heymoa.auth.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * `USER_DELETED` 소비(PRO-69, APP-1382). 아웃박스 발행 트랜잭션 안에서 남은 개인 데이터를 지우고, 지운 개인 채팅마다 ai 에
 * `CHAT_DELETED` 를 같은 트랜잭션에 남긴다. 이미 끝났으면 아무것도 안 한다(멱등). 실패하면 아웃박스가 재시도하고 실패 지표에 잡힌다.
 *
 * 탈퇴 요청 트랜잭션이 이미 한 것: 로그인 수단·이메일·사진 삭제, 세션 폐기, 데스크톱 흐름 삭제, 멤버 행 삭제와 위임·연동 회수.
 */
@Component
class PurgeDeletedUserHandler(
    private val store: UserDataPurgePort,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.MANDATORY)
    fun purge(userId: String) {
        if (!store.lockUnpurged(userId)) return
        val chatIds = store.chatIds(userId)
        val now = clock.instant()
        store.purge(userId, now)
        chatIds.forEach { chatId ->
            outbox.save(
                OutboxEvent.of(
                    eventType = AiDeletionOutboxEvent.CHAT_DELETED.name,
                    aggregateId = chatId,
                    payload = mapOf("chatId" to chatId, "deletedAt" to now.toString()),
                    now = now,
                ),
            )
        }
        log.info("탈퇴 개인 데이터 정리 완료: userId={}, chatCount={}", userId, chatIds.size)
    }
}

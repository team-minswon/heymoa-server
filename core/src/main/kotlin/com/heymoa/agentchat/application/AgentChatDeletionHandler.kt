package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 대화를 지운다(APP-1409). 사람이 지울 때([DeleteAgentChatService])와 노트를 지울 때([AgentChatNoteDeletionCleanup])가 함께 탄다.
 *
 * 부르는 쪽이 대화 행을 `FOR UPDATE` 로 잠근 트랜잭션에서 부른다. 메시지·턴·승인은 FK CASCADE 로 함께 사라지고, ai 의 체크포인트는 같은
 * 트랜잭션의 `CHAT_DELETED` 아웃박스가 지운다(ai 소비는 멱등). 대화 행에 자식을 쓰는 길(턴 생성·정산·승인 claim·되돌리기)은 모두 대화
 * 행을 `FOR KEY SHARE` 로 먼저 잡으므로, 삭제 뒤에 줄 선 쪽은 「대화 없음」을 받고 아무것도 쓰지 않는다.
 *
 * 도는 턴이 있으면 커밋 뒤에 취소 키를 건다. ai 의 펜스가 다음 체크포인트 쓰기에서 막지만, 그 전에 모델 호출을 멈춰 자리를 돌려준다.
 */
@Component
class AgentChatDeletionHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val outbox: OutboxEventRepository,
    private val streamWriter: AgentChatStreamWritePort,
    private val hints: UserEventHints,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.MANDATORY)
    fun delete(chats: List<AgentChat>) {
        if (chats.isEmpty()) return
        val chatIds = chats.map { requireNotNull(it.id) }
        val liveTurnIds = chatIds.mapNotNull { turnRepository.findLiveByChatId(it)?.id }
        agentChatRepository.deleteAll(chatIds)
        val now = clock.instant()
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
        chats.map { it.userId to it.workspaceId }.distinct().forEach { (userId, workspaceId) ->
            hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
        }
        afterCommit {
            liveTurnIds.forEach { turnId ->
                runCatching { streamWriter.markCancelled(turnId) }.onFailure {
                    log.warn(
                        "취소 키 설정 실패: turnId={}, reason=chat_deleted, exception={}",
                        turnId,
                        it.javaClass.simpleName,
                    )
                }
            }
        }
    }
}

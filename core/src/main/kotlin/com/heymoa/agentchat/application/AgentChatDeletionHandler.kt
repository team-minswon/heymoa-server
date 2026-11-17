package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AgentChatPurgePort
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class AgentChatDeletionHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val outbox: OutboxEventRepository,
    private val streamWriter: AgentChatStreamWritePort,
    private val hints: UserEventHints,
    private val clock: Clock,
) : AgentChatPurgePort {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.MANDATORY)
    fun delete(target: AgentChatDeletionTarget): List<AgentChat> {
        val chats = agentChatRepository.lockForDeletion(target)
        if (chats.isEmpty()) return chats
        val chatIds = chats.map { requireNotNull(it.id) }
        val liveTurnIds = turnRepository.findAllLiveByChatIds(chatIds).map { requireNotNull(it.id) }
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
        afterCommit { liveTurnIds.forEach(::cancel) }
        return chats
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllInWorkspace(workspaceId: String): Int =
        delete(AgentChatDeletionTarget.AllIn(workspaceId)).size

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllOfUser(userId: String): Int = delete(AgentChatDeletionTarget.AllOf(userId)).size

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllAboutProject(projectId: String, workspaceId: String): Int =
        delete(AgentChatDeletionTarget.OnlyAboutProject(projectId, workspaceId)).size

    private fun cancel(turnId: String) {
        runCatching { streamWriter.markCancelled(turnId) }.onFailure {
            log.warn("취소 키 설정 실패: turnId={}, reason=chat_deleted, exception={}", turnId, it.javaClass.simpleName)
        }
    }
}

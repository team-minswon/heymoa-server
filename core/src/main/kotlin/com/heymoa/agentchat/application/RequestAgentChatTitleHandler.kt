package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class RequestAgentChatTitleHandler(
    private val agentChatRepository: AgentChatRepository,
    private val outbox: OutboxEventRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun requestOnce(chatId: String, turnId: String, question: String, workspaceId: String?, now: Instant) {
        if (AgentChat.questionTitleOf(question).isEmpty()) return
        if (!agentChatRepository.markTitleAiRequested(chatId, now)) return
        outbox.save(
            OutboxEvent.of(
                eventType = AgentChatOutboxEvent.TITLE_REQUESTED.name,
                aggregateId = chatId,
                payload = buildMap {
                    put("turnId", turnId)
                    workspaceId?.let { put(LogContext.WORKSPACE_ID, it) }
                },
                now = now,
            ),
        )
    }
}

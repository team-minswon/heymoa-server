package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteAgentChatService(private val deletion: AgentChatDeletionHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, chatId: String) {
        val chat = deletion.delete(AgentChatDeletionTarget.One(chatId, userId)).singleOrNull()
            ?: throw AgentChatNotFoundException()
        afterCommit { log.info("에이전트 챗 삭제 완료: userId={}, workspaceId={}, chatId={}", userId, chat.workspaceId, chatId) }
    }
}

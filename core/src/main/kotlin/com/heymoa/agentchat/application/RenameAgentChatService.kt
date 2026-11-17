package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RenameAgentChatService(private val agentChatRepository: AgentChatRepository, private val hints: UserEventHints) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, chatId: String, title: String): AgentChatResult {
        val chat = agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()
        val normalized = AgentChat.namedTitleOf(title)
        val result = AgentChatResult.from(chat)
        if (normalized == chat.title) return result
        if (!agentChatRepository.rename(chatId, userId, normalized)) throw AgentChatNotFoundException()
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, chat.workspaceId))
        afterCommit { log.info("에이전트 챗 이름 변경 완료: workspaceId={}, chatId={}", chat.workspaceId, chatId) }
        return result.copy(title = normalized, titleSource = AgentChatTitleSource.USER)
    }
}

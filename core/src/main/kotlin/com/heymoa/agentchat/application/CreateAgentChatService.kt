package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        workspaceAccessHandler.requireMemberForShare(workspaceId, userId)
        val chat = AgentChatResult.from(agentChatRepository.save(AgentChat.create(userId, workspaceId, command.title)))
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
        afterCommit { log.info("에이전트 챗 생성 완료: userId={}, workspaceId={}, chatId={}", userId, workspaceId, chat.chatId) }
        return chat
    }
}

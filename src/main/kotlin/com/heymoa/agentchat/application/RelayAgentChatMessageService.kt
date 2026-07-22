package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service

/**
 * agent 채팅 메시지 중계: 소유·멤버십 검증 → 크리덴셜 → 유저 메시지 tee → AI SSE passthrough →
 * 정상 종료 시 assistant tee. 검증·크리덴셜이 tee보다 먼저다(탈퇴자 메시지가 히스토리에 남지 않게).
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    /** 스트림을 열기 전 fail-fast: 소유권 + 현재 멤버십 (scope 분기). */
    fun requireOwnedChat(userId: String, chatId: String) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        requireCurrentMembership(userId, chat)
    }

    fun relay(userId: String, chatId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        requireCurrentMembership(userId, chat)
        val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
        val requestedBy = userRepository.findById(userId)?.name ?: throw UserNotFoundException()
        appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

        var terminalEvent: Pair<String, String>? = null
        val finalContent = dispatchAgentChatHandler.stream(
            chatId,
            chat.scope,
            chat.workspaceId,
            chat.noteId,
            requestedBy,
            message,
            credentials.credentials,
        ) { name, data ->
            if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
        }
        if (finalContent != null) {
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
        }
        terminalEvent?.let { (name, data) -> onEvent(name, data) }
    }

    private fun requireCurrentMembership(userId: String, chat: AgentChat) {
        when (chat.scope) {
            AgentChatScope.NOTE -> noteAccessHandler.requireNoteMember(userId, requireNotNull(chat.noteId))
            AgentChatScope.WORKSPACE -> workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}

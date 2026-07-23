package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

/** 채팅 세션 소유자 검증을 담당하는 재사용 컴포넌트. */
@Component
class AgentChatAccessHandler(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    fun requireOwnedChat(userId: String, chatId: String): AgentChat =
        agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

    /**
     * 소유권 + **현재** 멤버십(scope 분기). 채팅 생성 시점의 권한만 믿으면 그 사이 워크스페이스에서
     * 제외되거나 노트 접근을 잃은 유저가 계속 도구를 쓰거나 승인할 수 있다.
     */
    fun requireOwnedChatWithCurrentMembership(userId: String, chatId: String): AgentChat {
        val chat = requireOwnedChat(userId, chatId)
        when (chat.scope) {
            AgentChatScope.NOTE -> noteAccessHandler.requireNoteMember(userId, requireNotNull(chat.noteId))
            AgentChatScope.WORKSPACE -> workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        }
        return chat
    }
}

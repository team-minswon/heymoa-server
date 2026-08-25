package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

/** 채팅 세션 소유자 검증을 담당하는 재사용 컴포넌트. */
@Component
class AgentChatAccessHandler(
    private val agentChatRepository: AgentChatRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    fun requireOwnedChat(userId: String, chatId: String): AgentChat =
        agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

    /**
     * 소유권 + **현재** 워크스페이스 멤버십. 채팅 생성 시점의 권한만 믿으면 그 사이 워크스페이스에서
     * 제외된 유저가 계속 도구를 쓰거나 승인할 수 있다.
     *
     * **갈래가 하나뿐이다.** 예전에는 스코프가 노트냐 워크스페이스냐로 갈려 노트 멤버십을 따로
     * 봤는데, 대화가 회의록을 소유하지 않게 되면서 워크스페이스 하나로 접혔다. 회의록 접근은
     * 이제 **턴마다** 범위 검사가 본다([ScopeAccessHandler]).
     */
    fun requireOwnedChatWithCurrentMembership(userId: String, chatId: String): AgentChat {
        val chat = requireOwnedChat(userId, chatId)
        workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        return chat
    }
}

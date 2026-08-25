package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 그 워크스페이스의 내 대화 목록.
 *
 * **권한은 404 다** — 워크스페이스 멤버가 아니면 존재를 은닉한다(생성과 같은 규칙).
 *
 * **상한이 50 고정이다.** cursor 는 대화가 실제로 쌓일 때 온다 — 이 저장소의 다른 목록과 같은
 * 관례이고, 그때가 삭제 기능과 함께 볼 시점이다. 넘기면 옛 대화에 못 닿는 것을 **알고도
 * 미룬다.**
 */
@Service
class GetAgentChatsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val agentChatQueryDao: AgentChatQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<AgentChatSummary> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return agentChatQueryDao.findByUserAndWorkspace(userId, workspaceId, MAX_CHATS)
    }

    companion object {
        /** 최근 50개 고정. **안 잰 값이지만 「대화가 쌓이기 전」이라는 근거는 있다.** */
        const val MAX_CHATS = 50
    }
}

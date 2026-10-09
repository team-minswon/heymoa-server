package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 그 워크스페이스의 내 대화 목록.
 *
 * 권한은 404 다 — 워크스페이스 멤버가 아니면 존재를 은닉한다(생성과 같은 규칙).
 *
 * 쪽 크기를 안 보내면 [DEFAULT_LIMIT] 이다 — 예전의 「최근 50개 고정」과 같은 응답이다. 그 뒤 대화는 커서
 * `(afterUpdatedAt, afterChatId)` 로 이어 읽는다.
 */
@Service
class GetAgentChatsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val agentChatQueryDao: AgentChatQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        limit: Int? = null,
        afterUpdatedAt: Instant? = null,
        afterChatId: String? = null,
    ): AgentChatListPage {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        // 커서는 둘을 함께 받는다. 유효한 값 중 하나만 오면 처음부터다(범위 밖 시각은 컨트롤러가 먼저 400 으로 거절한다).
        val after = if (afterUpdatedAt != null &&
            afterChatId != null
        ) {
            AgentChatListCursor(afterUpdatedAt, afterChatId)
        } else {
            null
        }
        return agentChatQueryDao.findPageByUserAndWorkspace(userId, workspaceId, limit ?: DEFAULT_LIMIT, after)
    }

    companion object {
        /** 쪽 크기를 안 보냈을 때. 예전 고정 상한과 같은 값이라 기존 호출의 응답이 그대로다. */
        const val DEFAULT_LIMIT = 50
    }
}

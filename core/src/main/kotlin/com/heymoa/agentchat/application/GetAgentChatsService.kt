package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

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
        const val DEFAULT_LIMIT = 50
    }
}

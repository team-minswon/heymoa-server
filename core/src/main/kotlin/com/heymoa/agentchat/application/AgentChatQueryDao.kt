package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.application.dto.AgentChatListPage

interface AgentChatQueryDao {
    fun findPageByUserAndWorkspace(
        userId: String,
        workspaceId: String,
        limit: Int,
        after: AgentChatListCursor?,
    ): AgentChatListPage
}

package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatScope

data class GetActiveAgentChatQuery(val scope: AgentChatScope, val workspaceId: String?, val noteId: String?)

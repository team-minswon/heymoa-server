package com.heymoa.agentchat.application.dto

import java.time.Instant

data class AgentChatListCursor(val updatedAt: Instant, val chatId: String)

data class AgentChatListPage(
    val chats: List<AgentChatSummary>,
    val hasMore: Boolean,
    val nextCursor: AgentChatListCursor?,
)

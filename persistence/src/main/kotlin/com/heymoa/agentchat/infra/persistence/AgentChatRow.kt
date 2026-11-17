package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentChatRow @QueryProjection constructor(
    val chatId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val updatedAt: Instant,
)

data class RunningTurnRow @QueryProjection constructor(
    val chatId: String,
    val turnId: String,
    val status: AgentChatTurnStatus,
)

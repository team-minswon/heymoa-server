package com.heymoa.agentchat.domain

import java.time.Instant

class AgentChatTurn private constructor(
    val id: String?,
    val chatId: String,
    val status: AgentChatTurnStatus,
    val failureCode: TurnFailureCode?,
    val heartbeatToken: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun start(chatId: String): AgentChatTurn =
            AgentChatTurn(null, chatId, AgentChatTurnStatus.IN_PROGRESS, null, null, Instant.EPOCH, Instant.EPOCH)

        fun restore(
            id: String,
            chatId: String,
            status: AgentChatTurnStatus,
            failureCode: TurnFailureCode?,
            heartbeatToken: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): AgentChatTurn = AgentChatTurn(id, chatId, status, failureCode, heartbeatToken, createdAt, updatedAt)
    }
}

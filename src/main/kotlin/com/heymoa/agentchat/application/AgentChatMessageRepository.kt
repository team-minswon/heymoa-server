package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage

interface AgentChatMessageRepository {
    fun save(message: AgentChatMessage): AgentChatMessage

    /** 그 턴의 질문 행. 승인 재개가 질문과 범위를 여기서 다시 읽는다. */
    fun findUserMessageByTurnId(turnId: String): AgentChatMessage?

    fun deleteByTurnId(turnId: String)
}

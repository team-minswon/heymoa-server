package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage

interface AgentChatMessageRepository {
    fun save(message: AgentChatMessage): AgentChatMessage

    /** 그 턴의 질문 행. 승인 재개가 질문과 범위를 여기서 다시 읽는다. */
    fun findUserMessageByTurnId(turnId: String): AgentChatMessage?

    /** 그 턴의 첫 답변 행. AI 제목이 답변 앞부분을 읽는다(APP-1431). 승인 카드·도구로만 끝난 턴이면 null. */
    fun findFirstAssistantMessageByTurnId(turnId: String): AgentChatMessage?

    fun deleteByTurnId(turnId: String)
}

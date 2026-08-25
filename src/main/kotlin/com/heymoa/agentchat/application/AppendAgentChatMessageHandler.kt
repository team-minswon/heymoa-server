package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 표시용 메시지 tee 저장. 유저 메시지와 최종 assistant 메시지 저장에 공용. */
@Component
class AppendAgentChatMessageHandler(private val agentChatMessageRepository: AgentChatMessageRepository) {
    /** 사용자 입력. 이 턴에 붙인 스코프를 함께 굳힌다. */
    @Transactional
    fun appendUser(chatId: String, content: String, scope: List<ScopeRef>) {
        agentChatMessageRepository.save(AgentChatMessage.createUser(chatId, content, scope))
    }

    /** 확정된 답변. 실제로 본 것을 함께 굳힌다. */
    @Transactional
    fun appendAssistant(chatId: String, content: String, refs: List<ScopeRef>) {
        agentChatMessageRepository.save(AgentChatMessage.createAssistant(chatId, content, refs))
    }

    @Transactional
    fun appendTool(
        chatId: String,
        content: String,
        toolName: String,
        toolDecision: String?,
        toolStatus: String?,
        toolUrl: String?,
    ) {
        agentChatMessageRepository.save(
            AgentChatMessage.createTool(chatId, content, toolName, toolDecision, toolStatus, toolUrl),
        )
    }
}

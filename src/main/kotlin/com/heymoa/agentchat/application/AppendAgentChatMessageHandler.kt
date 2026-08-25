package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 표시용 메시지 tee 저장.
 *
 * **모든 행이 `turnId`를 든다.** 실패한 턴의 도구 행이 어디 소속인지 알아야 화면을 그리고,
 * 재시도했을 때 앞 시도의 기록과 이번 시도가 안 섞인다.
 *
 * 유저 메시지는 이제 여기로 안 온다 — 턴 행과 **한 트랜잭션**으로 들어가야 해서
 * [AgentChatTurnCreationHandler]가 직접 저장한다. 둘이 갈리면 질문 없는 턴이나 턴 없는 질문이
 * 남고, 그 상태에서는 화면이 답할 수 없다.
 */
@Component
class AppendAgentChatMessageHandler(private val agentChatMessageRepository: AgentChatMessageRepository) {
    /** 확정된 답변. 실제로 본 것을 함께 굳힌다. */
    @Transactional
    fun appendAssistant(chatId: String, turnId: String, content: String, refs: List<ScopeRef>) {
        agentChatMessageRepository.save(AgentChatMessage.createAssistant(chatId, turnId, content, refs))
    }

    @Transactional
    fun appendTool(
        chatId: String,
        turnId: String,
        content: String,
        toolName: String,
        toolDecision: String?,
        toolStatus: String?,
        toolUrl: String?,
    ) {
        agentChatMessageRepository.save(
            AgentChatMessage.createTool(chatId, turnId, content, toolName, toolDecision, toolStatus, toolUrl),
        )
    }
}

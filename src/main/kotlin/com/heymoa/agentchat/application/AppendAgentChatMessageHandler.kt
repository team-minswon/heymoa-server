package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.TurnRow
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

    /**
     * 흘린 생각 문장. **델타마다 한 행이다.**
     *
     * `message_end.content` 같은 완성본 프레임이 없어 모을 자리가 없다. 모으려면 「문장이
     * 끝났다」를 릴레이가 판정해야 하는데, 그 판정을 두면 ai 가 문장을 어떻게 쪼개는지에
     * server 가 묶인다 — 화면은 어차피 이어 붙여 그린다.
     */
    @Transactional
    fun appendThinking(chatId: String, turnId: String, content: String) {
        agentChatMessageRepository.save(AgentChatMessage.createThinking(chatId, turnId, content))
    }

    @Transactional
    fun appendTool(chatId: String, turnId: String, row: TurnRow.Tool) {
        agentChatMessageRepository.save(
            AgentChatMessage.createTool(
                chatId,
                turnId,
                row.content,
                row.tool,
                row.decision,
                row.status,
                row.url,
                row.refs,
            ),
        )
    }
}

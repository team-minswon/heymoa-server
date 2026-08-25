package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
    private val scopeRefResolver: ScopeRefResolver,
) {
    /**
     * **범위를 읽을 때 다시 확인한다.** 대화가 회의록을 참조하지 않게 되면서 노트 삭제가
     * 채팅에 안 닿는다 — JSONB 에 죽은 id 가 남고, 그것을 화면이 못 그리게 여기서 제목을 지운다.
     *
     * 재검증은 **대화 하나에 쿼리 한 벌**이다. 행마다 부르면 메시지 수만큼 왕복이 난다.
     *
     * ★ **소유권이 아니라 현재 멤버십을 본다.** 재검증이 노트·프로젝트의 **지금 제목**을 다시
     * 당기므로, 소유권만 보면 워크스페이스에서 제거된 사람이 자기 옛 대화를 통해 그 뒤의 제목
     * 변경까지 계속 읽는다. 중계(`requireOwnedChatWithScope`)가 이미 같은 검사를 하고 있었고,
     * 여기만 빠져 있었다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, chatId: String): AgentChatHistoryResult {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val messages = agentChatMessageQueryDao.findByChatId(chatId)
        // USER 행은 `scope`, ASSISTANT 행은 `refs` 를 든다. 밖에서는 같은 필드 하나로 보인다.
        val resolved = scopeRefResolver.resolveAll(chat.workspaceId, messages.map { it.scope ?: it.refs })
        return AgentChatHistoryResult(
            messages = messages.zip(resolved) { projection, scope -> AgentChatMessageResult.from(projection, scope) },
            // 「도는 턴」의 정의가 `uq_agent_chat_turns_live` 의 조건과 같은 집합이다. 갈리면
            // 목록의 진행 배지가 끝난 턴을 도는 것으로 그린다.
            activeTurn = turnRepository.findLiveByChatId(chatId),
            lastTurn = turnRepository.findLatestByChatId(chatId),
        )
    }
}

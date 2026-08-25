package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
    private val scopeRefResolver: ScopeRefResolver,
) {
    /**
     * **범위를 읽을 때 다시 확인한다.** 대화가 회의록을 참조하지 않게 되면서 노트 삭제가
     * 채팅에 안 닿는다 — JSONB 에 죽은 id 가 남고, 그것을 화면이 못 그리게 여기서 제목을 지운다.
     *
     * 재검증은 **대화 하나에 쿼리 한 벌**이다. 행마다 부르면 메시지 수만큼 왕복이 난다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, chatId: String): List<AgentChatMessageResult> {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        val messages = agentChatMessageQueryDao.findByChatId(chatId)
        // USER 행은 `scope`, ASSISTANT 행은 `refs` 를 든다. 밖에서는 같은 필드 하나로 보인다.
        val resolved = scopeRefResolver.resolveAll(chat.workspaceId, messages.map { it.scope ?: it.refs })
        return messages.zip(resolved) { projection, scope -> AgentChatMessageResult.from(projection, scope) }
    }
}

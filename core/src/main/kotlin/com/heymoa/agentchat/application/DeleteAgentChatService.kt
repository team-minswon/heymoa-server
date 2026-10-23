package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 내 대화 하나를 지운다(APP-1409). 남의 대화와 없는 대화는 같은 404 다 — 갈라 답하면 존재가 샌다.
 *
 * 멤버십은 보지 않는다. 워크스페이스에서 빠진 사람도 자기 대화는 지울 수 있어야 한다. 도는 턴이 있어도 지운다 — 펜스는
 * [AgentChatDeletionHandler] 에 있다.
 */
@Service
class DeleteAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val deletion: AgentChatDeletionHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, chatId: String) {
        val chat = agentChatRepository.findByIdAndUserIdForUpdate(chatId, userId) ?: throw AgentChatNotFoundException()
        deletion.delete(listOf(chat))
        afterCommit { log.info("에이전트 챗 삭제 완료: userId={}, workspaceId={}, chatId={}", userId, chat.workspaceId, chatId) }
    }
}

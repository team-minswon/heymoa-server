package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatStreamGoneException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import org.springframework.stereotype.Component

/**
 * 턴 스트림을 열기 **전** 동기 검증. 헤더를 쓴 뒤에는 상태 코드를 못 내므로 emitter 를 만들기 전에 끝나야 한다.
 *
 * 소유권 판정이 턴 판정보다 먼저다 — 뒤집으면 남의 대화의 턴 존재가 404 와 다른 응답으로 샌다.
 */
@Component
class AgentChatTurnStreamAccessHandler(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val reader: AgentChatStreamReader,
) {
    fun require(userId: String, chatId: String, turnId: String): AgentChatTurn {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val turn =
            turnRepository.findById(turnId)?.takeIf { it.chatId == chatId } ?: throw AgentChatTurnNotFoundException()
        // 도는 턴은 키가 없어도 연다 — ai 가 아직 첫 프레임을 안 썼을 뿐이다. 끝난 턴의 키 없음만 TTL 소멸이다.
        if (turn.status.terminal && !reader.exists(turnId)) throw AgentChatStreamGoneException()
        return turn
    }
}

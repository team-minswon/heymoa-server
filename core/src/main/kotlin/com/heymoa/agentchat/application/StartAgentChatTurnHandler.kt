package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/** 트랜잭션을 [AgentChatTurnCreationHandler] 로 가른 것은 유니크 위반이 그 트랜잭션을 rollback-only 로 만들어 밖에서 잡아야 해서입니다. */
@Component
class StartAgentChatTurnHandler(
    private val creationHandler: AgentChatTurnCreationHandler,
    private val turnRepository: AgentChatTurnRepository,
) {
    fun start(userId: String, chatId: String, message: String, scope: List<ScopeRef>): String = try {
        creationHandler.create(userId, chatId, message, scope)
    } catch (e: DataIntegrityViolationException) {
        if (!e.violates(DbConstraint.AGENT_CHAT_TURN_LIVE)) throw e
        throw AgentChatTurnInProgressException(turnRepository.findLiveByChatId(chatId)?.id)
    }

    fun discard(turnId: String) = creationHandler.discard(turnId)
}

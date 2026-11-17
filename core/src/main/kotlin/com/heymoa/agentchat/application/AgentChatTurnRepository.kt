package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import java.time.Instant

interface AgentChatTurnRepository {
    fun save(turn: AgentChatTurn): AgentChatTurn

    fun findById(id: String): AgentChatTurn?

    fun findLiveByChatId(chatId: String): AgentChatTurn?

    fun findAllLiveByChatIds(chatIds: Collection<String>): List<AgentChatTurn>

    fun findLatestByChatId(chatId: String): AgentChatTurn?

    fun findAllLive(): List<AgentChatTurn>

    fun findByIdForUpdate(id: String): AgentChatTurn?

    fun delete(id: String)

    /** 실제로 굳혔으면 true. false 면 남이 먼저 굳혀 행과 종료 프레임을 이미 냈습니다. */
    fun settle(id: String, status: AgentChatTurnStatus, failureCode: TurnFailureCode?, now: Instant): Boolean

    fun settleTimeoutIfCurrent(id: String, updatedAt: Instant, heartbeatToken: String?, now: Instant): Boolean

    fun recordHeartbeatToken(id: String, token: String?, observedAt: Instant, now: Instant): Boolean

    fun resumeFromApproval(id: String, now: Instant): Boolean

    fun backToApproval(id: String, now: Instant): Boolean
}

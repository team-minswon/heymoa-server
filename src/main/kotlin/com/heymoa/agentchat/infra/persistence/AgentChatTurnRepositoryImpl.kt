package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class AgentChatTurnRepositoryImpl(private val jpaRepository: AgentChatTurnJpaRepository) : AgentChatTurnRepository {
    override fun save(turn: AgentChatTurn): AgentChatTurn = jpaRepository.saveAndFlush(turn)

    override fun findById(id: String): AgentChatTurn? = jpaRepository.findByIdOrNull(id)

    override fun findLiveByChatId(chatId: String): AgentChatTurn? =
        jpaRepository.findFirstByChatIdAndStatusIn(chatId, AgentChatTurnStatus.LIVE)

    override fun findLatestByChatId(chatId: String): AgentChatTurn? =
        jpaRepository.findFirstByChatIdOrderByCreatedAtDescIdDesc(chatId)

    override fun findAllInProgress(): List<AgentChatTurn> =
        jpaRepository.findAllByStatus(AgentChatTurnStatus.IN_PROGRESS)

    @Transactional
    override fun resumeFromApproval(id: String, now: Instant): Boolean = jpaRepository.resumeFromApproval(id, now) > 0

    @Transactional
    override fun backToApproval(id: String, now: Instant): Boolean = jpaRepository.backToApproval(id, now) > 0

    @Transactional
    override fun settle(
        id: String,
        status: AgentChatTurnStatus,
        failureCode: TurnFailureCode?,
        now: Instant,
    ): Boolean = jpaRepository.settleIfLive(id, status, failureCode, now, AgentChatTurnStatus.LIVE) > 0
}

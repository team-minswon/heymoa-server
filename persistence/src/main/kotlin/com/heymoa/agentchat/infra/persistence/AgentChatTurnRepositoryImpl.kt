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
    override fun save(turn: AgentChatTurn): AgentChatTurn =
        jpaRepository.saveAndFlush(AgentChatTurnEntity.from(turn)).toDomain()

    override fun findById(id: String): AgentChatTurn? = jpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findLiveByChatId(chatId: String): AgentChatTurn? =
        jpaRepository.findFirstByChatIdAndStatusIn(chatId, AgentChatTurnStatus.LIVE)?.toDomain()

    override fun findAllLiveByChatIds(chatIds: Collection<String>): List<AgentChatTurn> = if (chatIds.isEmpty()) {
        emptyList()
    } else {
        jpaRepository.findAllByChatIdInAndStatusIn(chatIds, AgentChatTurnStatus.LIVE).map { it.toDomain() }
    }

    override fun findLatestByChatId(chatId: String): AgentChatTurn? =
        jpaRepository.findFirstByChatIdOrderByCreatedAtDescIdDesc(chatId)?.toDomain()

    override fun findAllLive(): List<AgentChatTurn> =
        jpaRepository.findAllByStatusIn(AgentChatTurnStatus.LIVE).map { it.toDomain() }

    override fun findByIdForUpdate(id: String): AgentChatTurn? = jpaRepository.findForUpdate(id)?.toDomain()

    override fun delete(id: String) = jpaRepository.deleteById(id)

    @Transactional
    override fun settleTimeoutIfCurrent(
        id: String,
        updatedAt: Instant,
        heartbeatToken: String?,
        now: Instant,
    ): Boolean =
        jpaRepository.settleTimeoutIfCurrent(id, updatedAt, heartbeatToken, TurnFailureCode.TURN_TIMEOUT, now) > 0

    @Transactional
    override fun recordHeartbeatToken(id: String, token: String?, observedAt: Instant, now: Instant): Boolean =
        jpaRepository.recordHeartbeatToken(id, token, observedAt, now) > 0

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
    ): Boolean {
        // 승인 대기로는 실행에서만 간다. 대기 → 대기를 받으면 같은 카드의 정산이 카드까지의 행을 한 벌 더 만든다.
        val from = if (status == AgentChatTurnStatus.WAITING_APPROVAL) IN_PROGRESS_ONLY else AgentChatTurnStatus.LIVE
        return jpaRepository.settleIfLive(id, status, failureCode, now, from) > 0
    }

    private companion object {
        val IN_PROGRESS_ONLY = listOf(AgentChatTurnStatus.IN_PROGRESS)
    }
}

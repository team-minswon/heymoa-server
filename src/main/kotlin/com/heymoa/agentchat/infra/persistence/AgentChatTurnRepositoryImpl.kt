package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import org.springframework.data.domain.Limit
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
    override fun touch(id: String, now: Instant): Int = jpaRepository.touchIfInProgress(id, now)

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

    /**
     * 걷을 후보를 뽑고 **행마다** 굳힌다. 일괄 UPDATE 한 번이 더 싸지만, 그러면 그 사이 취소가
     * 굳힌 턴까지 "내가 걷었다"로 세어 실패와 취소가 화면에 둘 다 뜬다. 좀비는 드물어서
     * 행 수가 작고, 정확한 발행권이 그 비용보다 값싸다.
     *
     * 확정에 `settle` 이 아니라 [AgentChatTurnJpaRepository.failIfStillStale] 을 쓰는 이유:
     * 후보를 읽은 뒤 릴레이가 진전을 찍었을 수 있다. **상태만 보고 굳히면 방금 살아난 턴을
     * 죽인다.**
     */
    @Transactional
    override fun failStale(threshold: Instant, now: Instant): List<AgentChatTurn> =
        jpaRepository.findStaleIds(threshold, Limit.of(STALE_SWEEP_LIMIT))
            .filter { jpaRepository.failIfStillStale(it, threshold, now) > 0 }
            .mapNotNull { jpaRepository.findByIdOrNull(it) }

    companion object {
        /**
         * tick 하나가 걷는 상한. 평시에 0~1건이라 닿을 일이 없고, 닿는다면 프로세스가 무더기로
         * 죽은 뒤라 다음 tick이 이어서 걷는 편이 낫다 — 한 번에 다 처리하려다 tick 자체가
         * 오래 잡히면 그동안 새 좀비를 못 본다.
         */
        private const val STALE_SWEEP_LIMIT = 200
    }
}

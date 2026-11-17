package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatTurnJpaRepository : JpaRepository<AgentChatTurnEntity, String> {
    fun findFirstByChatIdAndStatusIn(chatId: String, statuses: Collection<AgentChatTurnStatus>): AgentChatTurnEntity?

    fun findAllByChatIdInAndStatusIn(
        chatIds: Collection<String>,
        statuses: Collection<AgentChatTurnStatus>,
    ): List<AgentChatTurnEntity>

    /**
     * 상태를 리터럴로 적습니다. 바인드 값이면 준비된 문장이 일반 계획으로 굳을 때 Postgres 가 부분 인덱스
     * `uq_agent_chat_turns_live` 조건을 증명하지 못해 전체 스캔이 됩니다.
     */
    @Query(
        "select t from AgentChatTurnEntity t where t.status in (" +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS, " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL)",
    )
    fun findAllLive(): List<AgentChatTurnEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AgentChatTurnEntity t where t.id = :id")
    fun findForUpdate(id: String): AgentChatTurnEntity?

    fun findFirstByChatIdOrderByCreatedAtDescIdDesc(chatId: String): AgentChatTurnEntity?

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = :status, t.failureCode = :failureCode, t.updatedAt = :now " +
            "where t.id = :id and t.status in :live",
    )
    fun settleIfLive(
        id: String,
        status: AgentChatTurnStatus,
        failureCode: TurnFailureCode?,
        now: Instant,
        live: Collection<AgentChatTurnStatus>,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.FAILED, " +
            "t.failureCode = :failureCode, t.updatedAt = :now where t.id = :id " +
            "and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS " +
            "and t.updatedAt = :observedAt " +
            "and (t.heartbeatToken = :token or (t.heartbeatToken is null and :token is null))",
    )
    fun settleTimeoutIfCurrent(
        id: String,
        observedAt: Instant,
        token: String?,
        failureCode: TurnFailureCode,
        now: Instant,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.heartbeatToken = :token, t.updatedAt = :now " +
            "where t.id = :id and t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS " +
            "and t.updatedAt = :observedAt",
    )
    fun recordHeartbeatToken(id: String, token: String?, observedAt: Instant, now: Instant): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS, " +
            "t.updatedAt = :now, t.heartbeatToken = null where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL",
    )
    fun resumeFromApproval(id: String, now: Instant): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update AgentChatTurnEntity t set t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.WAITING_APPROVAL, " +
            "t.updatedAt = :now where t.id = :id and t.status = " +
            "com.heymoa.agentchat.domain.AgentChatTurnStatus.IN_PROGRESS",
    )
    fun backToApproval(id: String, now: Instant): Int
}

package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ToolApprovalJpaRepository : JpaRepository<ToolApprovalEntity, String> {
    /**
     * native 인 것은 JPQL 에 INSERT ... ON CONFLICT 가 없어서입니다. 감사 필드는 AuditingEntityListener 가 persist 때만 채워 직접 넣습니다.
     * VALUES 가 아니라 SELECT 인 것은 대화가 지워진 뒤의 요청을 FK 예외가 아니라 0행으로 만들려는 것입니다.
     */
    @Modifying
    @Query(
        value = "insert into agent_chat_approvals " +
            "(id, chat_id, turn_id, requested_by_user_id, tool, summary, args, card, status, created_at, updated_at) " +
            "select :id, :chatId, :turnId, :requestedByUserId, :tool, :summary, " +
            "cast(:args as jsonb), cast(:card as jsonb), :status, :now, :now " +
            "from agent_chats c " +
            "where c.id = :chatId " +
            "on conflict (id) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(
        id: String,
        chatId: String,
        turnId: String?,
        requestedByUserId: String,
        tool: String,
        summary: String?,
        args: String?,
        card: String?,
        status: String,
        now: Instant,
    ): Int

    fun findFirstByTurnIdAndStatusOrderByCreatedAtDesc(turnId: String, status: ToolApprovalStatus): ToolApprovalEntity?

    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApprovalEntity a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING, " +
            "a.decision = :decision, a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun claimForResolution(id: String, decision: ToolApprovalDecision, now: Instant): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApprovalEntity a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING, " +
            "a.decision = null, a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING",
    )
    fun releaseClaim(id: String, now: Instant): Int

    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApprovalEntity a set a.requestHash = :requestHash, a.updatedAt = :now " +
            "where a.id = :id and (a.requestHash is null or a.requestHash = :requestHash)",
    )
    fun bindRequest(id: String, requestHash: String, now: Instant): Int
}

package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ToolApprovalJpaRepository : JpaRepository<ToolApprovalEntity, String> {
    /**
     * 없을 때만 등록 — 동시 도착의 PK 충돌을 예외 대신 0행으로 만든다. native로 쓰는 이유는 JPQL에
     * INSERT ... ON CONFLICT가 없어서다. 감사 필드는 AuditingEntityListener가 persist 시점에만
     * 채우므로 여기서 직접 넣는다.
     *
     * VALUES가 아니라 SELECT인 이유 — 대화가 삭제된 뒤 도착한 승인 요청을 0행으로 막는다. FK도 고아를
     * 막지만 FK 위반은 예외이고, 여기서 원하는 것은 호출부가 정상 결과로 다루는 0행이다.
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

    /**
     * `PENDING` 일 때만 `RESOLVING` 으로 — 승인 중계의 원자적 claim. 전이한 요청만 재개하므로
     * 더블 클릭의 두 번째 요청이 배제된다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        "update ToolApprovalEntity a set a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.RESOLVING, " +
            "a.decision = :decision, a.updatedAt = :now " +
            "where a.id = :id and a.status = com.heymoa.agentchat.domain.ToolApprovalStatus.PENDING",
    )
    fun claimForResolution(id: String, decision: ToolApprovalDecision, now: Instant): Int

    /**
     * claim 을 되돌린다. 재개할 자리가 없을 때만 부른다 — 여기서 굳히면 답을 절반 받은 턴이
     * 죽는다. `RESOLVING` 일 때만 도는 조건부 UPDATE라, 그 사이 확정된 것을 되살리지 않는다.
     */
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

package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentApprovalExecutionId
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

/** INSERT 가 전부 native 인 이유는 JPQL 에 `ON CONFLICT` 가 없어서다. */
interface AgentApprovalExecutionJpaRepository : JpaRepository<AgentApprovalExecution, AgentApprovalExecutionId> {
    @Modifying
    @Query(
        value = "insert into agent_chat_approval_executions (approval_id, item_key, created_at, updated_at) " +
            "values (:approvalId, :itemKey, :now, :now) " +
            "on conflict (approval_id, item_key) do nothing",
        nativeQuery = true,
    )
    fun claim(approvalId: String, itemKey: String, now: Instant): Int

    @Modifying
    @Query(
        value = "insert into agent_chat_approval_executions " +
            "(approval_id, item_key, status_code, response, created_at, updated_at) " +
            "values (:approvalId, :itemKey, :statusCode, cast(:response as jsonb), :now, :now) " +
            "on conflict (approval_id, item_key) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(approvalId: String, itemKey: String, statusCode: Int, response: String, now: Instant): Int

    @Modifying(clearAutomatically = true)
    @Query(
        value = "update agent_chat_approval_executions " +
            "set status_code = :statusCode, response = cast(:response as jsonb), updated_at = :now " +
            "where approval_id = :approvalId and item_key = :itemKey",
        nativeQuery = true,
    )
    fun complete(approvalId: String, itemKey: String, statusCode: Int, response: String, now: Instant): Int
}

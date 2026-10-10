package com.heymoa.agentchat.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

/** INSERT 가 전부 native 인 이유는 JPQL 에 `ON CONFLICT` 가 없어서입니다. 응답을 채우는 UPDATE 는 JPQL 입니다. */
interface AgentApprovalExecutionJpaRepository :
    JpaRepository<AgentApprovalExecutionEntity, AgentApprovalExecutionEntity.Key> {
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

    /**
     * 잡았지만 아직 비어 있는 키만 채웁니다. 잡지 않은 키와 이미 채운 키는 0행입니다. 같은 트랜잭션에서 서비스가 바꾼 엔티티가
     * 비우기(`clearAutomatically`)에 버려지지 않게 먼저 내보냅니다 — JPQL 은 네이티브와 달리 다른 표의 변경을 자동으로 내보내지 않습니다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        "update AgentApprovalExecutionEntity e " +
            "set e.statusCode = :statusCode, e.response = :response, e.updatedAt = :now " +
            "where e.id.approvalId = :approvalId and e.id.itemKey = :itemKey and e.statusCode is null",
    )
    fun complete(approvalId: String, itemKey: String, statusCode: Int, response: String, now: Instant): Int
}

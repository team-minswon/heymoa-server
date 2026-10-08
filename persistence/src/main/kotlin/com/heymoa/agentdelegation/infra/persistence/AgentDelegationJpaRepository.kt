package com.heymoa.agentdelegation.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface AgentDelegationJpaRepository : JpaRepository<AgentDelegationEntity, String> {
    fun existsByIdAndUserId(id: String, userId: String): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from AgentDelegationEntity d where d.id = :id")
    fun findByIdForUpdate(id: String): AgentDelegationEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from AgentDelegationEntity d where d.id = :id and d.userId = :userId")
    fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegationEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select d from AgentDelegationEntity d " +
            "where d.workspaceId = :workspaceId and d.userId = :userId and d.revokedAt is null",
    )
    fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId: String, userId: String): List<AgentDelegationEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from AgentDelegationEntity d where d.workspaceId = :workspaceId and d.revokedAt is null")
    fun findUnrevokedByWorkspaceIdForUpdate(workspaceId: String): List<AgentDelegationEntity>
}

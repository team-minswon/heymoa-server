package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentDelegation
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface AgentDelegationJpaRepository : JpaRepository<AgentDelegation, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from AgentDelegation d where d.id = :id")
    fun findByIdForUpdate(id: String): AgentDelegation?

    fun findByIdAndUserId(id: String, userId: String): AgentDelegation?

    fun findByWorkspaceIdAndUserIdAndRevokedAtIsNull(workspaceId: String, userId: String): List<AgentDelegation>
}

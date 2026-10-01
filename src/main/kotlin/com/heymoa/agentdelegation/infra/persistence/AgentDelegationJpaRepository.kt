package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentDelegation
import org.springframework.data.jpa.repository.JpaRepository

interface AgentDelegationJpaRepository : JpaRepository<AgentDelegation, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentDelegation?

    fun findByWorkspaceIdAndUserIdAndRevokedAtIsNull(workspaceId: String, userId: String): List<AgentDelegation>
}

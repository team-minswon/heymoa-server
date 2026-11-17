package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation

interface AgentDelegationRepository {
    fun save(delegation: AgentDelegation): AgentDelegation

    fun findById(id: String): AgentDelegation?

    fun existsByIdAndUserId(id: String, userId: String): Boolean

    fun findByIdForUpdate(id: String): AgentDelegation?

    fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegation?

    fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId: String, userId: String): List<AgentDelegation>

    fun findUnrevokedByWorkspaceIdForUpdate(workspaceId: String): List<AgentDelegation>
}

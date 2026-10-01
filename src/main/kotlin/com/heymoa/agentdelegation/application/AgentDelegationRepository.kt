package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation

interface AgentDelegationRepository {
    fun save(delegation: AgentDelegation): AgentDelegation

    /** 사용 판정이 쓴다 — 회수와 줄 세운다([ResolveAgentDelegationHandler]). */
    fun findByIdForUpdate(id: String): AgentDelegation?

    /** 본인 것만 찾는다. 남의 위임은 없는 것과 같다. */
    fun findByIdAndUserId(id: String, userId: String): AgentDelegation?

    /** 이 사람이 이 워크스페이스에 맡긴 것 가운데 아직 회수되지 않은 것. 만료된 것도 들어 있다. */
    fun findUnrevokedByWorkspaceIdAndUserId(workspaceId: String, userId: String): List<AgentDelegation>
}

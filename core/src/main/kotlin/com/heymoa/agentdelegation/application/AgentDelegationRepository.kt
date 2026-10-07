package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation

interface AgentDelegationRepository {
    fun save(delegation: AgentDelegation): AgentDelegation

    // 위임 행을 바꾸는 길(사용 판정·본인 회수·떠날 때 회수·외부 에이전트 끄기)은 모두 잠그고 읽는다. 잠그지 않으면 행 전체를 다시
    // 쓰는 쪽이 먼저 끝난 변경을 지운다 — 사용 기록이 회수를, 늦은 회수가 먼저 남은 사유를.

    fun findById(id: String): AgentDelegation?

    /** 본인 것인지만 본다. 읽기만 하는 길이라 잠그지 않는다. */
    fun existsByIdAndUserId(id: String, userId: String): Boolean

    /** 사용 판정이 쓴다([ResolveAgentDelegationHandler]). */
    fun findByIdForUpdate(id: String): AgentDelegation?

    /** 본인 것만 찾는다. 남의 위임은 없는 것과 같다. */
    fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegation?

    /** 이 사람이 이 워크스페이스에 맡긴 것 가운데 아직 회수되지 않은 것. 만료된 것도 들어 있다. */
    fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId: String, userId: String): List<AgentDelegation>

    /** 이 워크스페이스에 맡긴 것 가운데 아직 회수되지 않은 것. 누가 맡겼든, 만료된 것도 들어 있다. */
    fun findUnrevokedByWorkspaceIdForUpdate(workspaceId: String): List<AgentDelegation>
}

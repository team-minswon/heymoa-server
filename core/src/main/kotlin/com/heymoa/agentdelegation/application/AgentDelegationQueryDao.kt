package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import java.time.Instant

interface AgentDelegationQueryDao {
    /** 이 사람이 맡긴 위임 전부를 최근 것부터. 회수·만료된 것도 들어 있다 — 회수 사실이 화면에 남아야 한다. */
    fun findAllByUserId(userId: String): List<AgentDelegationProjection>

    /** 이 워크스페이스의 살아 있는(회수되지 않았고 [now] 에 만료되지 않은) 위임을 누가 맡겼든 최근 것부터. 관리자 목록이 쓴다. */
    fun findActiveByWorkspaceId(workspaceId: String, now: Instant): List<WorkspaceAgentDelegationProjection>

    /** 위임 하나의 도구 호출을 최근 것부터. 연결 확인·도구 목록처럼 도구 이름이 없는 요청은 빠진다. */
    fun findUsages(
        delegationId: String,
        limit: Long,
        afterOccurredAt: Instant?,
        afterUsageId: String?,
    ): List<AgentDelegationUsageProjection>
}

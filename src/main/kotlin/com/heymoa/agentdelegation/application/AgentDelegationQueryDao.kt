package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection

interface AgentDelegationQueryDao {
    /** 이 사람이 맡긴 위임 전부를 최근 것부터. 회수·만료된 것도 들어 있다 — 회수 사실이 화면에 남아야 한다. */
    fun findAllByUserId(userId: String): List<AgentDelegationProjection>
}

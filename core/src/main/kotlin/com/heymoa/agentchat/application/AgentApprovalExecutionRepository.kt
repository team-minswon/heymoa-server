package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentApprovalExecution

interface AgentApprovalExecutionRepository {
    fun find(approvalId: String, itemKey: String): AgentApprovalExecution?

    /**
     * 키를 잡습니다(ON CONFLICT DO NOTHING). 같은 키를 잡은 트랜잭션이 돌면 끝날 때까지 기다렸다가, 커밋했으면 false,
     * 롤백했으면 이쪽이 잡습니다. 트랜잭션 안에서만 부릅니다.
     */
    fun claim(approvalId: String, itemKey: String): Boolean

    fun complete(approvalId: String, itemKey: String, statusCode: Int, response: String)

    fun insertIfAbsent(approvalId: String, itemKey: String, statusCode: Int, response: String): Boolean
}

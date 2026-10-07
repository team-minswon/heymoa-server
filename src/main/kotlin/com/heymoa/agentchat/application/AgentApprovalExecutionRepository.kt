package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentApprovalExecution

interface AgentApprovalExecutionRepository {
    fun find(approvalId: String, itemKey: String): AgentApprovalExecution?

    /**
     * 키를 잡는다(ON CONFLICT DO NOTHING). 잡았으면 true. 같은 키를 잡은 트랜잭션이 아직 돌면 그것이 끝날
     * 때까지 기다렸다가, 커밋했으면 false, 롤백했으면 이쪽이 잡는다. 트랜잭션 안에서만 부른다.
     */
    fun claim(approvalId: String, itemKey: String): Boolean

    /** 잡은 키에 응답을 채운다. [claim] 과 같은 트랜잭션에서 부른다. */
    fun complete(approvalId: String, itemKey: String, statusCode: Int, response: String)

    /** 응답째 넣는다. 이미 있으면 넣지 않고 false. 업무 오류를 롤백 뒤 따로 남길 때 쓴다. */
    fun insertIfAbsent(approvalId: String, itemKey: String, statusCode: Int, response: String): Boolean
}

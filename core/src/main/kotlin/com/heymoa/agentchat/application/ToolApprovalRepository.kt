package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision

interface ToolApprovalRepository {
    /**
     * 같은 id 가 없을 때만 등록합니다(ON CONFLICT DO NOTHING). 「조회 후 save」는 JPA INSERT 가 커밋 시점에 나가 예외가 호출부
     * 밖에서 터지고, Postgres 는 제약 위반 시 트랜잭션 전체를 abort 해 잡아 복구할 수도 없습니다. 대화가 지워졌으면 false 입니다.
     */
    fun insertIfAbsent(approval: ToolApproval): Boolean

    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    fun findPendingByTurnId(turnId: String): ToolApproval?

    fun claimForResolution(id: String, decision: ToolApprovalDecision): Boolean

    fun releaseClaim(id: String): Boolean

    fun bindRequest(id: String, requestHash: String): Boolean
}

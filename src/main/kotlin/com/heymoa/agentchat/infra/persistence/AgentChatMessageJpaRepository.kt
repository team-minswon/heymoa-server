package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatMessageJpaRepository : JpaRepository<AgentChatMessage, String> {
    /**
     * 그 턴의 질문 행. **승인 응답이 본문에서 질문과 범위를 안 읽기 때문에** 필요하다 —
     * 브라우저가 보낸 값을 믿으면 **승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다**
     * (APP-487).
     */
    fun findFirstByTurnIdAndRoleOrderByCreatedAtAsc(turnId: String, role: AgentChatMessageRole): AgentChatMessage?
}

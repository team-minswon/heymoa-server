package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatSummary

interface AgentChatQueryDao {
    /**
     * 그 유저의 그 워크스페이스 대화를 `updatedAt` 내림차순으로. **첫 번째가 마지막으로 쓴 대화**다.
     *
     * **대화는 개인 것이다.** 워크스페이스만으로 좁히면 같은 워크스페이스에 있는 **남의 대화
     * 제목이 통째로 나간다** — 인덱스도 질의도 첫 축이 유저다.
     */
    fun findByUserAndWorkspace(userId: String, workspaceId: String, limit: Int): List<AgentChatSummary>
}

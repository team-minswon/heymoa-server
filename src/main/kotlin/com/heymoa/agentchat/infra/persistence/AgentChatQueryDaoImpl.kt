package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatQueryDao
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.QAgentChat.Companion.agentChat
import com.heymoa.agentchat.domain.QAgentChatTurn.Companion.agentChatTurn
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class AgentChatQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentChatQueryDao {
    override fun findByUserAndWorkspace(userId: String, workspaceId: String, limit: Int): List<AgentChatSummary> {
        val chats = queryFactory
            .select(agentChat.id, agentChat.title, agentChat.updatedAt)
            .from(agentChat)
            // 순서가 계약이다 — `idx_agent_chats_user_workspace_updated` 와 같은 축이다.
            .where(agentChat.userId.eq(userId), agentChat.workspaceId.eq(workspaceId))
            .orderBy(agentChat.updatedAt.desc(), agentChat.id.desc())
            .limit(limit.toLong())
            .fetch()
        if (chats.isEmpty()) return emptyList()

        // **한 번에 당긴다.** 대화마다 조회하면 50 왕복이 난다.
        val chatIds = chats.mapNotNull { it.get(agentChat.id) }
        val running = queryFactory
            .select(agentChatTurn.chatId, agentChatTurn.id, agentChatTurn.status)
            .from(agentChatTurn)
            .where(agentChatTurn.chatId.`in`(chatIds), agentChatTurn.status.`in`(AgentChatTurnStatus.LIVE))
            .fetch()
            .mapNotNull { row ->
                val chatId = row.get(agentChatTurn.chatId) ?: return@mapNotNull null
                val turnId = row.get(agentChatTurn.id) ?: return@mapNotNull null
                val status = row.get(agentChatTurn.status) ?: return@mapNotNull null
                chatId to RunningTurn(turnId, status)
            }
            // 대화당 도는 턴은 하나다(`uq_agent_chat_turns_live`). 둘이면 그 제약이 깨진 것이다.
            .toMap()

        return chats.map { row ->
            val chatId = requireNotNull(row.get(agentChat.id))
            AgentChatSummary(
                chatId = chatId,
                // 엔티티가 `nullable = false` 라 절대 null 이 아니다 — 빈 값이면 "새 대화" 다.
                title = requireNotNull(row.get(agentChat.title)),
                updatedAt = requireNotNull(row.get(agentChat.updatedAt)),
                runningTurn = running[chatId],
            )
        }
    }
}

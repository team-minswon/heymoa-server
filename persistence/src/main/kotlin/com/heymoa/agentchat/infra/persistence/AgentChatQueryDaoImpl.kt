package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatQueryDao
import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.agentchat.infra.persistence.QAgentChatEntity.Companion.agentChatEntity as agentChat
import com.heymoa.agentchat.infra.persistence.QAgentChatTurnEntity.Companion.agentChatTurnEntity as agentChatTurn

@Repository
class AgentChatQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentChatQueryDao {
    override fun findPageByUserAndWorkspace(
        userId: String,
        workspaceId: String,
        limit: Int,
        after: AgentChatListCursor?,
    ): AgentChatListPage {
        // 한 건 더 읽어 뒤에 더 있는지 안다.
        val rows = queryFactory
            .select(QAgentChatRow(agentChat.id, agentChat.title, agentChat.titleSource, agentChat.updatedAt))
            .from(agentChat)
            // 순서가 계약이다 — `idx_agent_chats_user_workspace_updated_id` 와 같은 축이다.
            .where(
                agentChat.userId.eq(userId),
                agentChat.workspaceId.eq(workspaceId),
                after?.let {
                    agentChat.updatedAt.lt(it.updatedAt)
                        .or(agentChat.updatedAt.eq(it.updatedAt).and(agentChat.id.lt(it.chatId)))
                },
            )
            .orderBy(agentChat.updatedAt.desc(), agentChat.id.desc())
            .limit(limit.toLong() + 1)
            .fetch()
        val hasMore = rows.size > limit
        val chats = rows.take(limit)
        if (chats.isEmpty()) return AgentChatListPage(emptyList(), false, null)

        // 한 번에 당긴다. 대화마다 조회하면 50 왕복이 난다.
        //
        // 집합이 [AgentChatTurnStatus.LIVE] 인 것이 요점이다 — `uq_agent_chat_turns_live` 의
        // 조건과 같아야 배지가 끝난 턴을 도는 것으로 그리거나 도는 턴을 놓치지 않는다.
        val running = queryFactory
            .select(QRunningTurnRow(agentChatTurn.chatId, agentChatTurn.id, agentChatTurn.status))
            .from(agentChatTurn)
            .where(
                agentChatTurn.chatId.`in`(chats.map { it.chatId }),
                agentChatTurn.status.`in`(AgentChatTurnStatus.LIVE),
            )
            .fetch()
            // 대화당 도는 턴은 하나다. 둘이면 그 제약이 깨진 것이고, 그때는 목록이 아니라
            // 인덱스를 봐야 한다.
            .associateBy { it.chatId }

        val summaries = chats.map { row ->
            AgentChatSummary(
                chatId = row.chatId,
                // 엔티티가 `nullable = false` 라 절대 null 이 아니다 — 빈 값이면 "새 대화" 다.
                title = row.title,
                titleSource = row.titleSource,
                updatedAt = row.updatedAt,
                runningTurn = running[row.chatId]?.let { RunningTurn(it.turnId, it.status) },
            )
        }
        val last = chats.last()
        return AgentChatListPage(
            summaries,
            hasMore,
            if (hasMore) AgentChatListCursor(last.updatedAt, last.chatId) else null,
        )
    }
}

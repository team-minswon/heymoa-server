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
        val rows = queryFactory
            .select(QAgentChatRow(agentChat.id, agentChat.title, agentChat.titleSource, agentChat.updatedAt))
            .from(agentChat)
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

        val running = queryFactory
            .select(QRunningTurnRow(agentChatTurn.chatId, agentChatTurn.id, agentChatTurn.status))
            .from(agentChatTurn)
            .where(
                agentChatTurn.chatId.`in`(chats.map { it.chatId }),
                agentChatTurn.status.`in`(AgentChatTurnStatus.LIVE),
            )
            .fetch()
            .associateBy { it.chatId }

        val summaries = chats.map { row ->
            AgentChatSummary(
                chatId = row.chatId,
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

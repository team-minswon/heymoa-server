package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatMessageQueryDao
import com.heymoa.agentchat.application.dto.AgentChatMessageProjection
import com.heymoa.agentchat.application.dto.QAgentChatMessageProjection
import com.heymoa.agentchat.domain.QAgentChatMessage.Companion.agentChatMessage
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class AgentChatMessageQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentChatMessageQueryDao {
    override fun findByChatId(chatId: String): List<AgentChatMessageProjection> = queryFactory
        .select(
            QAgentChatMessageProjection(
                agentChatMessage.role,
                agentChatMessage.content,
                agentChatMessage.toolName,
                agentChatMessage.toolDecision,
                agentChatMessage.toolStatus,
                agentChatMessage.toolUrl,
                agentChatMessage.createdAt,
            ),
        )
        .from(agentChatMessage)
        .where(agentChatMessage.chatId.eq(chatId))
        .orderBy(agentChatMessage.createdAt.asc(), agentChatMessage.id.asc())
        .fetch()
}

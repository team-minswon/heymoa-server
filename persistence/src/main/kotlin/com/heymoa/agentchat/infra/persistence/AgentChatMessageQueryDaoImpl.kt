package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatMessageQueryDao
import com.heymoa.agentchat.application.dto.AgentChatMessageProjection
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.querydsl.core.types.Expression
import com.querydsl.core.types.Path
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.agentchat.infra.persistence.QAgentChatMessageEntity.Companion.agentChatMessageEntity as agentChatMessage

@Repository
class AgentChatMessageQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentChatMessageQueryDao {
    override fun findByChatId(chatId: String): List<AgentChatMessageProjection> = queryFactory
        .select(
            QAgentChatMessageRow(
                agentChatMessage.turnId,
                agentChatMessage.role,
                agentChatMessage.content,
                agentChatMessage.scope.asRefs(),
                agentChatMessage.refs.asRefs(),
                agentChatMessage.toolName,
                agentChatMessage.toolDecision,
                agentChatMessage.toolStatus,
                agentChatMessage.toolUrl,
                agentChatMessage.createdAt,
                agentChatMessage.toolCard.asCard(),
            ),
        )
        .from(agentChatMessage)
        .where(agentChatMessage.chatId.eq(chatId))
        .orderBy(agentChatMessage.createdAt.asc(), agentChatMessage.id.asc())
        .fetch()
        .map { it.toProjection() }

    /** JSONB 경로는 `Path<X?>` 인데 `@QueryProjection` 생성자는 `Expression<X>` 를 받고 `Expression<T>` 가 불변이라 표기만 맞춥니다. null 여부는 그대로입니다. */
    @Suppress("UNCHECKED_CAST")
    private fun Path<ApprovalCard?>.asCard(): Expression<ApprovalCard> = this as Expression<ApprovalCard>

    @Suppress("UNCHECKED_CAST")
    private fun Path<List<ScopeRef>?>.asRefs(): Expression<List<ScopeRef>> = this as Expression<List<ScopeRef>>
}

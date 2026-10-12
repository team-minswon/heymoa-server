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

    /**
     * JSONB 컬럼은 nullable이라 경로가 `Path<List<ScopeRef>?>`인데, `@QueryProjection`이 만든
     * 생성자는 `Expression<List<ScopeRef>>`를 받는다. `Expression<T>`가 불변이라 서로 안 맞는다.
     *
     * null 여부는 그대로다 — 값이 없는 행은 여전히 null로 온다. 여기서 지우는 것은 컴파일러가
     * 보는 제네릭 표기뿐이고, 투영 파라미터가 nullable이라 받는 쪽이 그것을 다시 다룬다.
     */
    @Suppress("UNCHECKED_CAST")
    private fun Path<ApprovalCard?>.asCard(): Expression<ApprovalCard> = this as Expression<ApprovalCard>

    @Suppress("UNCHECKED_CAST")
    private fun Path<List<ScopeRef>?>.asRefs(): Expression<List<ScopeRef>> = this as Expression<List<ScopeRef>>
}

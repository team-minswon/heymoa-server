package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationQueryDao
import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.application.dto.QAgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.QAgentDelegationUsageProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.QAgentCredential.Companion.agentCredential
import com.heymoa.agentdelegation.domain.QAgentDelegation.Companion.agentDelegation
import com.heymoa.agentdelegation.domain.QAgentDelegationUsage.Companion.agentDelegationUsage
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AgentDelegationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentDelegationQueryDao {
    // 개인 토큰은 위임마다 하나다. 2단계에서 OAuth 자격이 같은 위임에 붙어도 줄이 늘지 않게 종류로 좁힌다.
    override fun findAllByUserId(userId: String): List<AgentDelegationProjection> = queryFactory
        .select(
            QAgentDelegationProjection(
                agentDelegation.id,
                agentDelegation.name,
                agentDelegation.workspaceId,
                workspace.name,
                agentCredential.tokenHint,
                agentDelegation.createdAt,
                agentDelegation.lastUsedAt,
                agentDelegation.expiresAt,
                agentDelegation.revokedAt,
                agentDelegation.revokeReason,
            ),
        )
        .from(agentDelegation)
        .join(workspace).on(workspace.id.eq(agentDelegation.workspaceId))
        .leftJoin(agentCredential).on(
            agentCredential.delegationId.eq(agentDelegation.id),
            agentCredential.kind.eq(AgentCredentialKind.PERSONAL_TOKEN),
        )
        .where(agentDelegation.userId.eq(userId))
        .orderBy(agentDelegation.createdAt.desc(), agentDelegation.id.desc())
        .fetch()

    override fun findUsages(
        delegationId: String,
        limit: Long,
        afterOccurredAt: Instant?,
        afterUsageId: String?,
    ): List<AgentDelegationUsageProjection> = queryFactory
        .select(
            QAgentDelegationUsageProjection(
                agentDelegationUsage.id,
                agentDelegationUsage.toolName,
                agentDelegationUsage.outcome,
                agentDelegationUsage.resultCount,
                agentDelegationUsage.occurredAt,
            ),
        )
        .from(agentDelegationUsage)
        .where(
            agentDelegationUsage.delegationId.eq(delegationId),
            agentDelegationUsage.toolName.isNotNull,
            olderThan(afterOccurredAt, afterUsageId),
        )
        .orderBy(agentDelegationUsage.occurredAt.desc(), agentDelegationUsage.id.desc())
        .limit(limit)
        .fetch()

    // 같은 시각에 여러 요청이 남을 수 있어 (occurredAt, id) 를 함께 비교한다. 내림차순이라 「뒤」가 과거다.
    private fun olderThan(afterOccurredAt: Instant?, afterUsageId: String?): BooleanExpression? {
        if (afterOccurredAt == null || afterUsageId == null) return null
        return agentDelegationUsage.occurredAt.lt(afterOccurredAt)
            .or(agentDelegationUsage.occurredAt.eq(afterOccurredAt).and(agentDelegationUsage.id.lt(afterUsageId)))
    }
}

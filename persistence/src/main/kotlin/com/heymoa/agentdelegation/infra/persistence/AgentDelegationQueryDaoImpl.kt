package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationQueryDao
import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.agentdelegation.infra.persistence.QAgentCredentialEntity.Companion.agentCredentialEntity as agentCredential
import com.heymoa.agentdelegation.infra.persistence.QAgentDelegationEntity.Companion.agentDelegationEntity as agentDelegation
import com.heymoa.agentdelegation.infra.persistence.QAgentDelegationUsageEntity.Companion.agentDelegationUsageEntity as agentDelegationUsage
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity as workspace

@Repository
class AgentDelegationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentDelegationQueryDao {
    // 위임 하나에 자격은 하나다(개인 토큰이든 OAuth 든 위임과 같이 만든다). 그래서 내부 조인이 줄을 늘리지도 줄이지도 않는다.
    override fun findAllByUserId(userId: String): List<AgentDelegationProjection> = queryFactory
        .select(
            QAgentDelegationRow(
                agentDelegation.id,
                agentDelegation.name,
                agentDelegation.workspaceId,
                workspace.name,
                agentCredential.kind,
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
        .join(agentCredential).on(agentCredential.delegationId.eq(agentDelegation.id))
        .where(agentDelegation.userId.eq(userId))
        .orderBy(agentDelegation.createdAt.desc(), agentDelegation.id.desc())
        .fetch()
        .map { it.toProjection() }

    override fun findUsages(
        delegationId: String,
        limit: Long,
        afterOccurredAt: Instant?,
        afterUsageId: String?,
    ): List<AgentDelegationUsageProjection> = queryFactory
        .select(
            QAgentDelegationUsageRow(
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
        .map { it.toProjection() }

    // 같은 시각에 여러 요청이 남을 수 있어 (occurredAt, id) 를 함께 비교한다. 내림차순이라 「뒤」가 과거다.
    private fun olderThan(afterOccurredAt: Instant?, afterUsageId: String?): BooleanExpression? {
        if (afterOccurredAt == null || afterUsageId == null) return null
        return agentDelegationUsage.occurredAt.lt(afterOccurredAt)
            .or(agentDelegationUsage.occurredAt.eq(afterOccurredAt).and(agentDelegationUsage.id.lt(afterUsageId)))
    }
}

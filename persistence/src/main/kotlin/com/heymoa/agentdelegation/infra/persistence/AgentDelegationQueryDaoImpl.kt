package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationQueryDao
import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.agentdelegation.infra.persistence.QAgentCredentialEntity.Companion.agentCredentialEntity as agentCredential
import com.heymoa.agentdelegation.infra.persistence.QAgentDelegationEntity.Companion.agentDelegationEntity as agentDelegation
import com.heymoa.agentdelegation.infra.persistence.QAgentDelegationUsageEntity.Companion.agentDelegationUsageEntity as agentDelegationUsage
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity as workspace
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class AgentDelegationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentDelegationQueryDao {
    // 위임 하나에 자격은 많아야 하나다(개인 토큰이든 OAuth 든 위임과 같이 만든다). 끊은 위임은 자격이 지워져(APP-1420) 왼쪽 조인으로
    // 토큰 앞자리만 비고, 종류는 위임 행이 갖는다.
    override fun findAllByUserId(userId: String): List<AgentDelegationProjection> = queryFactory
        .select(
            QAgentDelegationRow(
                agentDelegation.id,
                agentDelegation.name,
                agentDelegation.workspaceId,
                workspace.name,
                agentDelegation.credentialKind,
                agentDelegation.allowsTaskChanges,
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
        .leftJoin(agentCredential).on(agentCredential.delegationId.eq(agentDelegation.id))
        .where(agentDelegation.userId.eq(userId))
        .orderBy(agentDelegation.createdAt.desc(), agentDelegation.id.desc())
        .fetch()
        .map { it.toProjection() }

    override fun findActiveByWorkspaceId(workspaceId: String, now: Instant): List<WorkspaceAgentDelegationProjection> =
        queryFactory
            .select(
                QWorkspaceAgentDelegationRow(
                    agentDelegation.id,
                    agentDelegation.name,
                    agentDelegation.credentialKind,
                    agentDelegation.allowsTaskChanges,
                    agentDelegation.userId,
                    MemberNameExpressions.effective(workspaceMember, user.name),
                    agentDelegation.createdAt,
                    agentDelegation.lastUsedAt,
                ),
            )
            .from(agentDelegation)
            .join(user).on(user.id.eq(agentDelegation.userId))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(agentDelegation.workspaceId)))
            .where(
                agentDelegation.workspaceId.eq(workspaceId),
                agentDelegation.revokedAt.isNull,
                agentDelegation.expiresAt.gt(now),
            )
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

package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationQueryDao
import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.QAgentDelegationProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.QAgentCredential.Companion.agentCredential
import com.heymoa.agentdelegation.domain.QAgentDelegation.Companion.agentDelegation
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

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
}

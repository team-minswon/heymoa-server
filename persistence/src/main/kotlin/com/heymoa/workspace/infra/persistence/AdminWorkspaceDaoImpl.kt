package com.heymoa.workspace.infra.persistence

import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity
import com.heymoa.workspace.application.AdminWorkspaceDao
import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.AdminWorkspaceProjection
import com.heymoa.workspace.domain.WorkspaceStatus
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AdminWorkspaceDaoImpl(private val queryFactory: JPAQueryFactory) : AdminWorkspaceDao {
    override fun findPage(afterCreatedAt: Instant?, afterId: String?, limit: Int): List<AdminWorkspaceProjection> {
        val w = workspaceEntity
        val cursor = if (afterCreatedAt != null && afterId != null) {
            w.createdAt.lt(afterCreatedAt).or(w.createdAt.eq(afterCreatedAt).and(w.id.lt(afterId)))
        } else {
            null
        }
        return queryFactory
            .select(QAdminWorkspaceRow(w.id, w.name, w.createdAt))
            .from(w)
            .where(w.status.eq(WorkspaceStatus.ACTIVE), cursor)
            .orderBy(w.createdAt.desc(), w.id.desc())
            .limit(limit.toLong())
            .fetch()
            .map(AdminWorkspaceRow::toProjection)
    }

    override fun findMembers(workspaceIds: Collection<String>): List<AdminWorkspaceMemberProjection> {
        if (workspaceIds.isEmpty()) return emptyList()
        val m = workspaceMemberEntity
        val u = userEntity
        return queryFactory
            .select(QAdminWorkspaceMemberRow(m.workspaceId, u.id, u.name, u.email, m.role, m.createdAt))
            .from(m)
            .join(u).on(u.id.eq(m.userId))
            .where(m.workspaceId.`in`(workspaceIds), u.deletedAt.isNull)
            .orderBy(m.workspaceId.asc(), m.createdAt.asc(), m.id.asc())
            .fetch()
            .map(AdminWorkspaceMemberRow::toProjection)
    }
}

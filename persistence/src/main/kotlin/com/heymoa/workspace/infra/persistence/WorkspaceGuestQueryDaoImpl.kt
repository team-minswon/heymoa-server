package com.heymoa.workspace.infra.persistence

import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.heymoa.workspace.application.WorkspaceGuestQueryDao
import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest

@Repository
class WorkspaceGuestQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceGuestQueryDao {
    /** `count(*)` 가 아니라 `count(noteParticipantEntity.id)` 입니다. leftJoin 의 NULL 행이 1로 세어지지 않게 합니다. */
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceGuestProjection> =
        findPageByWorkspaceId(workspaceId, null, null).guests

    override fun findPageByWorkspaceId(
        workspaceId: String,
        limit: Int?,
        after: WorkspaceGuestCursor?,
    ): WorkspaceGuestListPage {
        val query = queryFactory
            .select(
                QWorkspaceGuestRow(
                    workspaceGuest.id,
                    workspaceGuest.displayName,
                    noteParticipantEntity.id.count(),
                    workspaceGuest.createdAt,
                ),
            )
            .from(workspaceGuest)
            .leftJoin(noteParticipantEntity).on(noteParticipantEntity.guestId.eq(workspaceGuest.id))
            .where(
                workspaceGuest.workspaceId.eq(workspaceId),
                after?.let {
                    workspaceGuest.displayName.gt(it.displayName)
                        .or(workspaceGuest.displayName.eq(it.displayName).and(workspaceGuest.id.gt(it.guestId)))
                },
            )
            .groupBy(workspaceGuest.id, workspaceGuest.displayName, workspaceGuest.createdAt)
            .orderBy(workspaceGuest.displayName.asc(), workspaceGuest.id.asc())
        val rows = (if (limit == null) query else query.limit(limit.toLong() + 1)).fetch().map { it.toProjection() }
        val hasMore = limit != null && rows.size > limit
        val guests = if (hasMore) rows.take(limit!!) else rows
        val last = guests.lastOrNull()
        val totalCount = if (after == null && !hasMore) {
            guests.size.toLong()
        } else {
            queryFactory.select(workspaceGuest.id.count()).from(workspaceGuest)
                .where(workspaceGuest.workspaceId.eq(workspaceId)).fetchOne() ?: 0L
        }
        val next = if (hasMore && last != null) WorkspaceGuestCursor(last.displayName, last.guestId) else null
        // 목록과 count 는 두 번의 SELECT 라 전체 수가 읽은 수보다 작을 수 있습니다(READ COMMITTED). 읽은 수 밑으로 내리지 않습니다.
        return WorkspaceGuestListPage(guests, maxOf(totalCount, guests.size.toLong()), hasMore, next)
    }

    override fun countNotesByGuestId(guestId: String): Long = queryFactory
        .select(noteParticipantEntity.id.count())
        .from(noteParticipantEntity)
        .where(noteParticipantEntity.guestId.eq(guestId))
        .fetchOne() ?: 0L
}

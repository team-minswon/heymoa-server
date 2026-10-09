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
    /**
     * 회의 수를 `leftJoin` + `count` 로 한 번에 센다. 목록을 먼저 읽고 하나씩 세면 N+1 이고,
     * 그 N 은 워크스페이스가 임시 참여자를 만들수록 는다.
     *
     * `count(noteParticipantEntity.id)` 다 — `count(*)` 면 참여 기록이 하나도 없는 임시 참여자도
     * leftJoin 이 만든 NULL 행 때문에 1로 세어진다.
     */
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
        // 한 건 더 읽어 뒤에 더 있는지 안다. 쪽 크기가 없으면 전건이다.
        val rows = (if (limit == null) query else query.limit(limit.toLong() + 1)).fetch().map { it.toProjection() }
        val hasMore = limit != null && rows.size > limit
        val guests = if (hasMore) rows.take(limit!!) else rows
        val last = guests.lastOrNull()
        // 전체 수는 커서·쪽 크기와 무관하다. 쪽을 다 읽은 경우(커서 없음·한 쪽에 다 담김)에는 이미 센 것과 같아 다시 묻지 않는다.
        val totalCount = if (after == null && !hasMore) {
            guests.size.toLong()
        } else {
            queryFactory.select(workspaceGuest.id.count()).from(workspaceGuest)
                .where(workspaceGuest.workspaceId.eq(workspaceId)).fetchOne() ?: 0L
        }
        val next = if (hasMore && last != null) WorkspaceGuestCursor(last.displayName, last.guestId) else null
        // 목록과 count 는 두 번의 SELECT 라 그 사이 지워지면 전체 수가 읽은 수보다 작을 수 있다(READ COMMITTED).
        // 응답이 스스로 모순(목록 2명·전체 0명)되지 않게 읽은 수 밑으로는 내리지 않는다.
        return WorkspaceGuestListPage(guests, maxOf(totalCount, guests.size.toLong()), hasMore, next)
    }

    override fun countNotesByGuestId(guestId: String): Long = queryFactory
        .select(noteParticipantEntity.id.count())
        .from(noteParticipantEntity)
        .where(noteParticipantEntity.guestId.eq(guestId))
        .fetchOne() ?: 0L
}

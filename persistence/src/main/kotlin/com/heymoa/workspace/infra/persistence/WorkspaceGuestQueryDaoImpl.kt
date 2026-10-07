package com.heymoa.workspace.infra.persistence

import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.heymoa.workspace.application.WorkspaceGuestQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceGuestProjection
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.domain.QWorkspaceGuest.Companion.workspaceGuest
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceGuestQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceGuestQueryDao {
    /**
     * 회의 수를 `leftJoin` + `count` 로 한 번에 센다. 목록을 먼저 읽고 하나씩 세면 N+1 이고,
     * 그 N 은 워크스페이스가 임시 참여자를 만들수록 는다.
     *
     * `count(noteParticipantEntity.id)` 다 — `count(*)` 면 참여 기록이 하나도 없는 임시 참여자도
     * leftJoin 이 만든 NULL 행 때문에 1로 세어진다.
     */
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceGuestProjection> = queryFactory
        .select(
            QWorkspaceGuestProjection(
                workspaceGuest.id,
                workspaceGuest.displayName,
                noteParticipantEntity.id.count(),
                workspaceGuest.createdAt,
            ),
        )
        .from(workspaceGuest)
        .leftJoin(noteParticipantEntity).on(noteParticipantEntity.guestId.eq(workspaceGuest.id))
        .where(workspaceGuest.workspaceId.eq(workspaceId))
        .groupBy(workspaceGuest.id, workspaceGuest.displayName, workspaceGuest.createdAt)
        .orderBy(workspaceGuest.displayName.asc(), workspaceGuest.id.asc())
        .fetch()

    override fun countNotesByGuestId(guestId: String): Long = queryFactory
        .select(noteParticipantEntity.id.count())
        .from(noteParticipantEntity)
        .where(noteParticipantEntity.guestId.eq(guestId))
        .fetchOne() ?: 0L
}

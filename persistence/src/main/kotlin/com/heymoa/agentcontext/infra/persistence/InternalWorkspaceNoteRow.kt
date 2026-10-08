package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [InternalWorkspaceNoteProjection] 으로 나간다. */
data class InternalWorkspaceNoteRow @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val createdAt: Instant,
    val hasAnalysis: Boolean,
) {
    fun toProjection(): InternalWorkspaceNoteProjection =
        InternalWorkspaceNoteProjection(noteId, title, meetingStatus, createdAt, hasAnalysis)
}

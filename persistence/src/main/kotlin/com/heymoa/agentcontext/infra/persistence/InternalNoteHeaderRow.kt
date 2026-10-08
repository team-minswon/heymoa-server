package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalNoteHeaderProjection
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [InternalNoteHeaderProjection] 으로 나간다. */
data class InternalNoteHeaderRow @QueryProjection constructor(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val projectId: String,
) {
    fun toProjection(): InternalNoteHeaderProjection =
        InternalNoteHeaderProjection(noteId, title, meetingStatus, projectId)
}

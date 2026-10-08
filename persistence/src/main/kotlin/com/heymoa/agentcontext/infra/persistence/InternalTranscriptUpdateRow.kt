package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [InternalTranscriptUpdateProjection] 으로 나간다. */
data class InternalTranscriptUpdateRow @QueryProjection constructor(
    val noteId: String,
    val maxSequence: Long,
    val meetingEnded: Boolean,
) {
    fun toProjection(): InternalTranscriptUpdateProjection =
        InternalTranscriptUpdateProjection(noteId, maxSequence, meetingEnded)
}

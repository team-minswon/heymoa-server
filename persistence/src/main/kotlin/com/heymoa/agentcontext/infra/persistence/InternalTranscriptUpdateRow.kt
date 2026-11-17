package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.querydsl.core.annotations.QueryProjection

data class InternalTranscriptUpdateRow @QueryProjection constructor(
    val noteId: String,
    val maxSequence: Long,
    val meetingEnded: Boolean,
) {
    fun toProjection(): InternalTranscriptUpdateProjection =
        InternalTranscriptUpdateProjection(noteId, maxSequence, meetingEnded)
}

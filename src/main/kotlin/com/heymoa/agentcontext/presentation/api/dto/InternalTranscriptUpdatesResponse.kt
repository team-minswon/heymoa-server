package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection

data class InternalTranscriptUpdatesResponse(val notes: List<InternalTranscriptUpdateResponse>) {
    data class InternalTranscriptUpdateResponse(
        val noteId: String,
        val maxSequence: Long,
        val meetingEnded: Boolean,
        /** 따로 저장하지 않는다 — 회의가 끝난 뒤에는 `sequence`가 안 늘어 [maxSequence] 와 같다. */
        val boundarySequence: Long?,
    )

    companion object {
        fun from(projections: List<InternalTranscriptUpdateProjection>): InternalTranscriptUpdatesResponse =
            InternalTranscriptUpdatesResponse(
                projections.map { projection ->
                    InternalTranscriptUpdateResponse(
                        noteId = projection.noteId,
                        maxSequence = projection.maxSequence,
                        meetingEnded = projection.meetingEnded,
                        boundarySequence = if (projection.meetingEnded) projection.maxSequence else null,
                    )
                },
            )
    }
}

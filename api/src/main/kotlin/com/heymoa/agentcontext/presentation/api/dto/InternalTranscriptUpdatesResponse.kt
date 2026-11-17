package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection

data class InternalTranscriptUpdatesResponse(val notes: List<InternalTranscriptUpdateResponse>) {
    data class InternalTranscriptUpdateResponse(
        val noteId: String,
        val maxSequence: Long,
        val meetingEnded: Boolean,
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

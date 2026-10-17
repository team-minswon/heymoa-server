package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentTranscriptPage
import java.time.Instant

data class AgentTranscriptPageResponse(
    val segments: List<Segment>,
    val throughSequence: Long,
    val nextAfterSequence: Long?,
    val hasMore: Boolean,
    val meetingEnded: Boolean,
) {
    data class Segment(
        val segmentId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val finalizedAt: Instant,
        val speakerLabel: String?,
        val speaker: AgentSpeakerResponse?,
    )

    companion object {
        fun from(result: AgentTranscriptPage) = AgentTranscriptPageResponse(
            result.segments.map {
                Segment(
                    it.segmentId,
                    it.sequence,
                    it.text,
                    it.startedAtMs,
                    it.endedAtMs,
                    it.finalizedAt,
                    it.speakerLabel,
                    result.speakers[it.segmentId]?.let(AgentSpeakerResponse::from),
                )
            },
            result.throughSequence,
            result.nextAfterSequence,
            result.hasMore,
            result.meetingEnded,
        )
    }
}

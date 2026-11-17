package com.heymoa.diarization.presentation.api.dto

import com.heymoa.transcription.application.dto.NoteTranscript

data class SpeakerListResponse(val speakers: List<Speaker>) {
    data class Speaker(
        val label: String,
        val speakingMs: Long,
        val segmentCount: Int,
        val representativeSegmentId: String,
        val assignedParticipantId: String?,
        val assignedName: String?,
        val confirmed: Boolean,
    )

    companion object {
        fun from(diarization: NoteTranscript.Diarization) = SpeakerListResponse(
            diarization.speakers.map {
                Speaker(
                    it.label,
                    it.speakingMs,
                    it.segmentCount,
                    it.representativeSegmentId,
                    it.assignedParticipantId,
                    it.assignedName,
                    it.confirmed,
                )
            },
        )
    }
}

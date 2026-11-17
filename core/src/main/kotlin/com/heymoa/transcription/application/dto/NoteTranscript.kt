package com.heymoa.transcription.application.dto

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.TranscriptGaps
import java.time.Instant

data class NoteTranscript(
    val recording: Recording,
    val diarization: Diarization,
    val segments: List<TranscriptSegmentProjection>,
    val gaps: List<AudioGaps.Gap>,
    val transcriptGaps: List<TranscriptGaps.Gap>,
) {
    data class Recording(
        val startedAt: Instant,
        val seal: RecordingSeal?,
        val durationMs: Long,
        val audioRetained: Boolean,
    )

    data class Diarization(val status: Status, val speakers: List<Speaker>) {
        enum class Status { NOT_REQUESTED, ASSEMBLING, SUBMITTED, MAPPED, FAILED }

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
            val NOT_REQUESTED = Diarization(Status.NOT_REQUESTED, emptyList())
        }
    }
}

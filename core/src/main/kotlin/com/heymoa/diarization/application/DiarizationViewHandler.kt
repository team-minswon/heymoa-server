package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.transcription.application.TranscriptDiarizationReader
import com.heymoa.transcription.application.dto.NoteTranscript
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class DiarizationViewHandler(
    private val viewQuery: DiarizationViewQueryDao,
    private val assignmentRepository: SpeakerAssignmentRepository,
) : TranscriptDiarizationReader {
    @Transactional(readOnly = true)
    override fun of(noteId: String): NoteTranscript.Diarization {
        val job = viewQuery.jobStatus(noteId) ?: return NoteTranscript.Diarization.NOT_REQUESTED
        val status = statusOf(job.stage, job.outcome)
        if (status != NoteTranscript.Diarization.Status.MAPPED) {
            return NoteTranscript.Diarization(status, emptyList())
        }

        val turns = viewQuery.turns(job.jobId)
        val segmentsByLabel = viewQuery.labeledSegments(noteId).groupBy { it.speakerLabel }
        val assigned = assignmentRepository.findAssignedByNoteId(noteId).associateBy { it.speakerLabel }

        val speakers = turns.groupBy { it.speakerLabel }.map { (label, labelTurns) ->
            val segments = segmentsByLabel[label].orEmpty()
            NoteTranscript.Diarization.Speaker(
                label = label,
                speakingMs = labelTurns.sumOf { it.durationMs },
                segmentCount = segments.size,
                representativeSegmentId = segments
                    .minWithOrNull(
                        compareByDescending<SpeakerSegmentProjection> {
                            it.durationMs
                        }.thenBy { it.startedAtMs },
                    )
                    ?.segmentId.orEmpty(),
                assignedParticipantId = assigned[label]?.participantId,
                assignedName = assigned[label]?.name,
                confirmed = assigned.containsKey(label),
            )
        }.sortedByDescending { it.speakingMs }

        return NoteTranscript.Diarization(status, speakers)
    }

    @Transactional(readOnly = true)
    fun labelAssignments(noteId: String, labels: Set<String>? = null): Map<String, String?>? {
        val job = viewQuery.jobStatus(noteId) ?: return null
        if (statusOf(job.stage, job.outcome) != NoteTranscript.Diarization.Status.MAPPED) return null
        return assignmentRepository.findAssignedByNoteId(noteId, labels).associate {
            it.speakerLabel to it.participantId
        }
    }

    private fun statusOf(stage: DiarizationStage, outcome: DiarizationOutcome?): NoteTranscript.Diarization.Status =
        when {
            outcome == DiarizationOutcome.FAILED -> NoteTranscript.Diarization.Status.FAILED

            stage == DiarizationStage.READY || stage == DiarizationStage.ASSEMBLING ||
                stage == DiarizationStage.SUBMITTING ->
                NoteTranscript.Diarization.Status.ASSEMBLING

            stage == DiarizationStage.SUBMITTED -> NoteTranscript.Diarization.Status.SUBMITTED

            else -> NoteTranscript.Diarization.Status.MAPPED
        }
}

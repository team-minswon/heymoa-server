package com.heymoa.analysis.application.dto

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import java.time.Instant

data class MeetingAnalysisSource(
    val noteId: String,
    val projectId: String,
    val workspaceId: String,
    val approvalVersion: Long,
    val meetingStatus: MeetingStatus,
    val meetingEndedAt: Instant?,
    val contents: Contents,
    val taskStatuses: Map<String, KnowledgeTaskStatus> = emptyMap(),
    val language: Language? = null,
) {
    data class Contents(
        val utterances: List<TranscriptSegmentProjection>,
        val proposals: List<ProposalRevisionProjection>,
        val runs: List<Run>,
        val diarization: Diarization?,
        val labelAssignments: List<LabelAssignment>,
        val participants: List<Participant>,
        val agendas: List<Agenda>,
    ) {
        val applyOrderKnown: Boolean
            get() = runs.all { it.completedAt == null || it.completionOrder != null }
    }

    data class Run(
        val runId: String,
        val fromSequence: Long,
        val toSequence: Long,
        val status: TranscriptAnalysisRunStatus,
        val completionOrder: Long?,
        val completedAt: Instant?,
    )

    data class Diarization(val outcome: DiarizationOutcome?, val speakerSourceSegmentIds: List<String>?)

    data class LabelAssignment(val label: String, val participantId: String?)
    data class Agenda(val agendaId: String, val content: String)

    data class Participant(val participantId: String, val name: String, val userId: String?, val guestId: String?)
}

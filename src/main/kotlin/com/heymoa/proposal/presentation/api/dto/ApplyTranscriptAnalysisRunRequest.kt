package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

data class ApplyTranscriptAnalysisRunRequest(
    @field:Min(1) val fromSequence: Long,
    @field:Min(1) val toSequence: Long,
    @field:Valid val deltas: List<ProposalDeltaRequest>,
    val drops: List<TranscriptAnalysisDropReason>,
) {
    fun toCommand(noteId: String, runId: String): ApplyTranscriptAnalysisRunCommand = ApplyTranscriptAnalysisRunCommand(
        noteId = noteId,
        runId = runId,
        fromSequence = fromSequence,
        toSequence = toSequence,
        deltas = deltas.map(ProposalDeltaRequest::toDelta),
        drops = drops,
    )
}

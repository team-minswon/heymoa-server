package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonFormat
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

data class ApplyTranscriptAnalysisRunRequest(
    @field:Min(1) val fromSequence: Long,
    @field:Min(1) val toSequence: Long,
    val deltas: List<@Valid ProposalDeltaRequest>,
    @field:JsonFormat(with = [JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE])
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

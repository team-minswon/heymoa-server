package com.heymoa.agentcontext.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.proposal.application.dto.AnalysisCandidateLedger
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus

data class InternalNoteContextResponse(
    val noteId: String,
    val title: String,
    val meetingStatus: MeetingStatus,
    val transcript: List<TranscriptLineResponse>,
    val analysis: AnalysisSummaryResponse?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val candidateLedger: CandidateLedgerResponse?,
) {
    data class TranscriptLineResponse(
        val text: String,
        val startMs: Long,
        val speaker: String?,
        val speakerAssigned: Boolean,
    )

    data class AnalysisSummaryResponse(
        val overview: String,
        val actionItems: String,
        val decisions: String,
        val pendingApproval: Boolean,
    )

    data class CandidateLedgerResponse(val snapshotKey: String, val candidates: List<CandidateLedgerEntryResponse>)

    data class CandidateLedgerEntryResponse(
        val candidateId: String,
        val revision: Long,
        val kind: ProposalKind,
        val status: ProposalStatus,
        val closeReason: ProposalCloseReason?,
        val content: String,
        val evidenceLinks: List<CandidateEvidenceLinkResponse>,
        val createdSequence: Long?,
        val lastEvidenceSequence: Long?,
        val aiSemanticRevisionCount: Int?,
    )

    data class CandidateEvidenceLinkResponse(val segmentId: String, val sequence: Long, val role: CitationRole)

    companion object {
        fun from(result: InternalNoteContextResult): InternalNoteContextResponse = InternalNoteContextResponse(
            noteId = result.noteId,
            title = result.title,
            meetingStatus = result.meetingStatus,
            transcript = result.transcript.map {
                TranscriptLineResponse(it.text, it.startMs, it.speaker, it.speakerAssigned)
            },
            analysis = result.analysis?.let {
                AnalysisSummaryResponse(it.overview, it.actionItems, it.decisions, it.pendingApproval)
            },
            candidateLedger = result.candidateLedger?.toResponse(),
        )

        private fun AnalysisCandidateLedger.toResponse() = CandidateLedgerResponse(
            snapshotKey = snapshotKey,
            candidates = candidates.map { it.toResponse() },
        )

        private fun AnalysisCandidateLedgerEntry.toResponse() = CandidateLedgerEntryResponse(
            candidateId = candidateId,
            revision = revision,
            kind = kind,
            status = status,
            closeReason = closeReason,
            content = content,
            evidenceLinks = evidenceLinks.map { it.toResponse() },
            createdSequence = createdSequence,
            lastEvidenceSequence = lastEvidenceSequence,
            aiSemanticRevisionCount = aiSemanticRevisionCount,
        )

        private fun AnalysisCandidateEvidenceLink.toResponse() = CandidateEvidenceLinkResponse(
            segmentId = segmentId,
            sequence = sequence,
            role = role,
        )
    }
}

package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalSemanticKey
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.ApplyLimits
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalDraft

/**
 * 반영 요청이 원장에 들어가도 되는지. DB 를 보지 않는다 — 대상의 현재 판([heads])과 인용 줄의 번호([sequences])는 부르는 쪽이
 * 잠근 뒤 찾아 넘긴다. 어긋나면 [TranscriptAnalysisApplyInvalidException] 을 던진다.
 */
class TranscriptAnalysisApplyValidation(private val metadataMaxBytes: Long) {
    fun validate(
        command: ApplyTranscriptAnalysisRunCommand,
        heads: Map<String, Proposal>,
        sequences: Map<String, Long>,
    ) {
        if (command.deltas.size + command.drops.size > ApplyLimits.MAX_DELTAS) {
            invalid(TranscriptAnalysisRejectReason.DELTA_COUNT_EXCEEDED)
        }
        if (command.semanticUnitCount > ApplyLimits.MAX_SEMANTIC_UNITS) {
            invalid(TranscriptAnalysisRejectReason.SEMANTIC_UNIT_COUNT_EXCEEDED)
        }
        val targets = command.deltas.mapNotNull { it.target?.proposalId }
        if (targets.size != targets.toSet().size) invalid(TranscriptAnalysisRejectReason.TARGET_DUPLICATED)
        command.deltas.forEach { validate(it, heads, sequences, command) }
    }

    private fun validate(
        delta: ProposalDelta,
        heads: Map<String, Proposal>,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        val head = delta.target?.let { target ->
            val head = heads[target.proposalId] ?: invalid(TranscriptAnalysisRejectReason.TARGET_UNKNOWN)
            if (head.status != ProposalStatus.OPEN) invalid(TranscriptAnalysisRejectReason.TARGET_NOT_OPEN)
            if (head.key.revision != target.revision) invalid(TranscriptAnalysisRejectReason.TARGET_REVISION_MISMATCH)
            head
        }
        delta.operation.validate(delta, head)?.let(::invalid)
        metadata(delta.metadata)
        metadata(delta.proposalMetadata)
        citations(delta.citations, sequences, command)
        delta.results.forEach { result(it, sequences, command) }
        val keys = delta.results.map { ProposalSemanticKey.of(it.kind, it.content) }
        if (ProposalSemanticKey.hasDuplicate(keys)) invalid(TranscriptAnalysisRejectReason.RESULT_SEMANTIC_DUPLICATE)
    }

    private fun result(draft: ProposalDraft, sequences: Map<String, Long>, command: ApplyTranscriptAnalysisRunCommand) {
        metadata(draft.proposalMetadata)
        citations(draft.citations, sequences, command)
    }

    private fun citations(
        citations: List<Citation>,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        if (citations.distinctBy { it.segmentId to it.role }.size != citations.size) {
            invalid(TranscriptAnalysisRejectReason.CITATION_DUPLICATED)
        }
        citations.forEach { citation ->
            metadata(citation.metadata)
            val sequence =
                sequences[citation.segmentId] ?: invalid(TranscriptAnalysisRejectReason.CITATION_SEGMENT_UNKNOWN)
            val allowed = if (citation.role == CitationRole.REFERENCES) {
                sequence <= command.toSequence
            } else {
                sequence in command.fromSequence..command.toSequence
            }
            if (!allowed) invalid(TranscriptAnalysisRejectReason.CITATION_SEQUENCE_OUT_OF_BATCH)
        }
    }

    private fun metadata(json: String) {
        if (json.toByteArray(Charsets.UTF_8).size > metadataMaxBytes) {
            invalid(TranscriptAnalysisRejectReason.METADATA_TOO_LARGE)
        }
    }

    private fun invalid(reason: TranscriptAnalysisRejectReason): Nothing =
        throw TranscriptAnalysisApplyInvalidException(reason)
}

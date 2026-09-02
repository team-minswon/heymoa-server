package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalRevisionProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ProposalRevisionResponse(
    val proposalId: String,
    val revision: Long,
    val operation: ContextCandidateOperation,
    val revisionSource: ContextCandidateRevisionSource,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
    val resolvesProposalId: String?,
    val citations: List<ProposalCitationResponse>,
) {
    companion object {
        fun from(projection: ProposalRevisionProjection) = ProposalRevisionResponse(
            proposalId = projection.proposalId,
            revision = projection.revision,
            operation = projection.operation,
            revisionSource = projection.revisionSource,
            kind = projection.kind,
            status = projection.status,
            closeReason = projection.closeReason,
            content = projection.content,
            createdSequence = projection.originSequence,
            lastEvidenceSequence = projection.lastCitedSequence,
            aiSemanticRevisionCount = projection.aiSemanticRevisionCount,
            resolvesProposalId = projection.resolvesProposalId,
            citations = projection.citations.map(ProposalCitationResponse::from),
        )
    }
}

package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalOperationKind
import com.heymoa.proposal.domain.ProposalRevisionSource
import com.heymoa.proposal.domain.ProposalStatus

data class ProposalRevisionResponse(
    val proposalId: String,
    val revision: Long,
    val operation: ProposalOperationKind,
    val revisionSource: ProposalRevisionSource,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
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

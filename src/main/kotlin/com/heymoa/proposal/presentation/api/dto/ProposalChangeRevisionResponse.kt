package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonRawValue
import com.heymoa.proposal.application.dto.ProposalChangeRevisionProjection
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus

data class ProposalChangeRevisionResponse(
    val proposalId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val createdSequence: Long,
    val citations: List<ProposalCitationRefResponse>,
    @get:JsonRawValue val metadata: String,
) {
    companion object {
        fun from(revision: ProposalChangeRevisionProjection) = ProposalChangeRevisionResponse(
            proposalId = revision.proposalId,
            revision = revision.revision,
            kind = revision.kind,
            status = revision.status,
            closeReason = revision.closeReason,
            content = revision.content,
            createdSequence = revision.originSequence,
            citations = revision.citations.map(ProposalCitationRefResponse::from),
            metadata = revision.metadata,
        )
    }
}

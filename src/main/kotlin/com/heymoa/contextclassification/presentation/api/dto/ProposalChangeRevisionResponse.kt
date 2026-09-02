package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonRawValue
import com.heymoa.contextclassification.application.dto.ProposalChangeRevisionProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ProposalChangeRevisionResponse(
    val proposalId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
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

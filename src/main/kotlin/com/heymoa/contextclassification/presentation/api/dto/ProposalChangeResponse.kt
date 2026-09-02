package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonRawValue
import com.heymoa.contextclassification.application.dto.ProposalChangeProjection

data class ProposalChangeResponse(
    val cursor: String,
    val operation: String,
    val proposalId: String,
    val revisions: List<ProposalChangeRevisionResponse>,
    val addedCitationsRevision: Long?,
    val addedCitations: List<ProposalCitationRefResponse>,
    @get:JsonRawValue val metadata: String,
) {
    companion object {
        fun from(change: ProposalChangeProjection) = ProposalChangeResponse(
            cursor = ProposalChangeCursorCodec.encode(change.cursor),
            operation = change.operation,
            proposalId = change.proposalId,
            revisions = change.revisions.map(ProposalChangeRevisionResponse::from),
            addedCitationsRevision = change.addedCitationsRevision,
            addedCitations = change.addedCitations.map(ProposalCitationRefResponse::from),
            metadata = change.metadata,
        )
    }
}

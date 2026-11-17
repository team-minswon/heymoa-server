package com.heymoa.proposal.application.dto

data class ProposalChangeProjection(
    val cursor: Long,
    val operation: String,
    val proposalId: String,
    val revisions: List<ProposalChangeRevisionProjection>,
    val addedCitationsRevision: Long?,
    val addedCitations: List<ProposalCitationRef>,
    val metadata: String,
)

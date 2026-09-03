package com.heymoa.proposal.application.dto

data class ProposalRevisionHistoryProjection(val proposalId: String, val revisions: List<ProposalRevisionProjection>)

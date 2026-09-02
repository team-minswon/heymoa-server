package com.heymoa.contextclassification.application.dto

data class ProposalRevisionHistoryProjection(val proposalId: String, val revisions: List<ProposalRevisionProjection>)

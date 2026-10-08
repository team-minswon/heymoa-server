package com.heymoa.proposal.application.dto

import com.heymoa.shared.application.dto.ProposalRevisionProjection

data class ProposalRevisionHistoryProjection(val proposalId: String, val revisions: List<ProposalRevisionProjection>)

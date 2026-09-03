package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.ProposalKind

data class ProposalDraft(
    val kind: ProposalKind,
    val content: String,
    val citations: List<Citation>,
    val proposalMetadata: String,
)

package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateKind

data class ProposalDraft(
    val kind: ContextCandidateKind,
    val content: String,
    val citations: List<Citation>,
    val proposalMetadata: String,
)

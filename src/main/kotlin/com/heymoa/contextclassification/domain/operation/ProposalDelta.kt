package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ProposalKey

/** 요청의 delta 하나. 어느 필드가 있어야 하는지는 [operation] 의 `fields` 가 정한다. */
data class ProposalDelta(
    val operation: ProposalOperation,
    val target: ProposalKey?,
    val kind: ContextCandidateKind?,
    val content: String?,
    val results: List<ProposalDraft>,
    val citations: List<Citation>,
    val metadata: String,
    val proposalMetadata: String,
) {
    fun draft(): ProposalDraft = ProposalDraft(checkNotNull(kind), checkNotNull(content), citations, proposalMetadata)
}

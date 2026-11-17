package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalKind

data class ProposalDelta(
    val operation: ProposalOperation,
    val target: ProposalKey?,
    val kind: ProposalKind?,
    val content: String?,
    val results: List<ProposalDraft>,
    val citations: List<Citation>,
    val metadata: String,
    val proposalMetadata: String,
) {
    fun draft(): ProposalDraft = ProposalDraft(checkNotNull(kind), checkNotNull(content), citations, proposalMetadata)

    fun shapeIs(target: Boolean, kind: Boolean = false, content: Boolean = false, results: Boolean = false): Boolean =
        (this.target != null) == target &&
            (this.kind != null) == kind &&
            (this.content != null) == content &&
            this.results.isNotEmpty() == results
}

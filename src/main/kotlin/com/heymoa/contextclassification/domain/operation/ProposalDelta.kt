package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ProposalKey

/** 요청의 delta 하나. 어느 필드가 있어야 하는지는 [operation] 이 [ProposalOperation.validate] 에서 본다. */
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

    /** 실린 필드가 정확히 이 조합인가. 인용은 어느 연산이든 있어도 되고 없어도 된다. */
    fun shapeIs(target: Boolean, kind: Boolean = false, content: Boolean = false, results: Boolean = false): Boolean =
        (this.target != null) == target &&
            (this.kind != null) == kind &&
            (this.content != null) == content &&
            this.results.isNotEmpty() == results
}

package com.heymoa.contextclassification.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 명제의 판 하나. `(proposalId, revision)` 이 곧 낙관적 잠금이다. */
@Embeddable
data class ProposalKey(
    @Column(name = "proposal_id", length = 13, nullable = false)
    val proposalId: String,
    @Column(nullable = false)
    val revision: Long,
) {
    init {
        require(revision > 0) { "판은 1부터입니다." }
    }

    fun next(): ProposalKey = ProposalKey(proposalId, revision + 1)
}

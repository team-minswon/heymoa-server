package com.heymoa.proposal.domain

/** 명제의 판 하나. `(proposalId, revision)` 이 곧 낙관적 잠금이다. */
data class ProposalKey(val proposalId: String, val revision: Long) {
    init {
        require(revision > 0) { "판은 1부터입니다." }
    }

    fun next(): ProposalKey = ProposalKey(proposalId, revision + 1)
}

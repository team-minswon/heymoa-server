package com.heymoa.proposal.domain

data class ProposalKey(val proposalId: String, val revision: Long) {
    init {
        require(revision > 0) { "판은 1부터입니다." }
    }

    fun next(): ProposalKey = ProposalKey(proposalId, revision + 1)
}

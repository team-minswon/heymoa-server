package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal

data class LedgerPlan(val proposals: List<Proposal>, val citations: List<PlannedCitation>) {
    companion object {
        fun of(vararg entries: Pair<Proposal, List<Citation>>): LedgerPlan = LedgerPlan(
            entries.map { it.first },
            entries.flatMap { (proposal, citations) -> citations.map { PlannedCitation(proposal.key, it) } },
        )
    }
}

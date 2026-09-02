package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.Proposal

/** 변경 하나가 원장에 쓸 판과 인용. 순서대로 저장한다. */
data class LedgerPlan(val proposals: List<Proposal>, val citations: List<PlannedCitation>) {
    companion object {
        fun of(vararg entries: Pair<Proposal, List<Citation>>): LedgerPlan = LedgerPlan(
            entries.map { it.first },
            entries.flatMap { (proposal, citations) -> citations.map { PlannedCitation(proposal.key, it) } },
        )
    }
}

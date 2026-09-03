package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal

class LedgerPlanContext(
    val changeId: Long,
    val head: Proposal?,
    private val newProposalId: () -> String,
    private val sequenceOf: (segmentId: String) -> Long,
    private val fromSequence: Long,
) {
    fun newProposal(draft: ProposalDraft): Proposal = Proposal.first(
        newProposalId(),
        changeId,
        draft.kind,
        draft.content,
        draft.citations.map { sequenceOf(it.segmentId) }.filter { it >= fromSequence }.minOrNull() ?: fromSequence,
        draft.proposalMetadata,
    )

    fun requireHead(): Proposal = checkNotNull(head)
}

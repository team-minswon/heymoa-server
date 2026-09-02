package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.Proposal

class LedgerPlanContext(
    val changeId: Long,
    val head: Proposal?,
    private val newProposalId: () -> String,
    private val sequenceOf: (segmentId: String) -> Long,
) {
    fun newProposal(draft: ProposalDraft): Proposal = Proposal.first(
        newProposalId(),
        changeId,
        draft.kind,
        draft.content,
        draft.citations.filter { it.role == ContextEvidenceRole.SUPPORTS }.minOf { sequenceOf(it.segmentId) },
        draft.proposalMetadata,
    )

    fun requireHead(): Proposal = checkNotNull(head)
}

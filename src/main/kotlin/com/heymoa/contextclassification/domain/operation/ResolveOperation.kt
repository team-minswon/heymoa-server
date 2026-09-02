package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason

object ResolveOperation : ProposalOperation {
    override val name = "RESOLVE"
    override val fields = setOf(DeltaField.TARGET, DeltaField.RESULTS)
    override val target = TargetRule.OPEN_QUESTION
    override val contentMustChange = false
    override val results = 1..3
    override val citations = CitationRule.NONE

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan {
        val closed = context.requireHead()
            .close(context.changeId, ContextCandidateCloseReason.RESOLVED, delta.proposalMetadata)
        val created = delta.results.map { context.newProposal(it) to it.citations }
        return LedgerPlan.of(closed to emptyList(), *created.toTypedArray())
    }
}

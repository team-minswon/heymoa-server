package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextApplyRejectReason
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.Proposal

object ResolveOperation : ProposalOperation {
    override val name = "RESOLVE"

    override fun validate(delta: ProposalDelta, head: Proposal?): ContextApplyRejectReason? = when {
        !delta.shapeIs(target = true, results = true) || delta.citations.isNotEmpty() ->
            ContextApplyRejectReason.DELTA_FIELDS_INVALID

        checkNotNull(head).kind != ContextCandidateKind.QUESTION -> ContextApplyRejectReason.TARGET_NOT_QUESTION

        delta.results.size > ApplyLimits.MAX_RESULTS -> ContextApplyRejectReason.RESULT_COUNT_INVALID

        delta.results.any {
            it.citations.size > ApplyLimits.MAX_CITATIONS
        } -> ContextApplyRejectReason.CITATION_COUNT_INVALID

        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan {
        val closed = context.requireHead()
            .close(context.changeId, ContextCandidateCloseReason.RESOLVED, delta.proposalMetadata)
        val created = delta.results.map { context.newProposal(it) to it.citations }
        return LedgerPlan.of(closed to emptyList(), *created.toTypedArray())
    }
}

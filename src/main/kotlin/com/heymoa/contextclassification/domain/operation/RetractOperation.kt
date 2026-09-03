package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextApplyRejectReason
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.Proposal

object RetractOperation : ProposalOperation {
    override val name = "RETRACT"

    override fun validate(delta: ProposalDelta, head: Proposal?): ContextApplyRejectReason? = when {
        !delta.shapeIs(target = true) -> ContextApplyRejectReason.DELTA_FIELDS_INVALID
        delta.citations.size > ApplyLimits.MAX_CITATIONS -> ContextApplyRejectReason.CITATION_COUNT_INVALID
        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().close(context.changeId, ContextCandidateCloseReason.RETRACTED, delta.proposalMetadata) to
            delta.citations,
    )
}

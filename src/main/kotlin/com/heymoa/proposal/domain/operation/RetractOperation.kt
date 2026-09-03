package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

object RetractOperation : ProposalOperation {
    override val name = "RETRACT"

    override fun validate(delta: ProposalDelta, head: Proposal?): TranscriptAnalysisRejectReason? = when {
        !delta.shapeIs(target = true) -> TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID
        delta.citations.size > ApplyLimits.MAX_CITATIONS -> TranscriptAnalysisRejectReason.CITATION_COUNT_INVALID
        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().close(context.changeId, ProposalCloseReason.RETRACTED, delta.proposalMetadata) to
            delta.citations,
    )
}

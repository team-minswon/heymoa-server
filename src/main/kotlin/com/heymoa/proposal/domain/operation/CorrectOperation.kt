package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

object CorrectOperation : ProposalOperation {
    override val name = "CORRECT"

    override fun validate(delta: ProposalDelta, head: Proposal?): TranscriptAnalysisRejectReason? = when {
        !delta.shapeIs(target = true, content = true) -> TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID
        delta.citations.size > ApplyLimits.MAX_CITATIONS -> TranscriptAnalysisRejectReason.CITATION_COUNT_INVALID
        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().revise(context.changeId, checkNotNull(delta.content), delta.proposalMetadata) to
            delta.citations,
    )
}

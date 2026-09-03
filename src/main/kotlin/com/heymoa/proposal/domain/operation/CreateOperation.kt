package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

object CreateOperation : ProposalOperation {
    override val name = "CREATE"

    override fun validate(delta: ProposalDelta, head: Proposal?): TranscriptAnalysisRejectReason? = when {
        !delta.shapeIs(
            target = false,
            kind = true,
            content = true,
        ) -> TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID

        delta.citations.size > ApplyLimits.MAX_CITATIONS -> TranscriptAnalysisRejectReason.CITATION_COUNT_INVALID

        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan =
        LedgerPlan.of(context.newProposal(delta.draft()) to delta.citations)
}

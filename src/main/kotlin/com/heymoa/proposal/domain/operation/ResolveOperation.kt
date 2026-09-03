package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

object ResolveOperation : ProposalOperation {
    override val name = "RESOLVE"

    override fun validate(delta: ProposalDelta, head: Proposal?): TranscriptAnalysisRejectReason? = when {
        !delta.shapeIs(target = true, results = true) || delta.citations.isNotEmpty() ->
            TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID

        checkNotNull(head).kind != ProposalKind.QUESTION -> TranscriptAnalysisRejectReason.TARGET_NOT_QUESTION

        delta.results.size > ApplyLimits.MAX_RESULTS -> TranscriptAnalysisRejectReason.RESULT_COUNT_INVALID

        delta.results.any {
            it.citations.size > ApplyLimits.MAX_CITATIONS
        } -> TranscriptAnalysisRejectReason.CITATION_COUNT_INVALID

        else -> null
    }

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan {
        val closed = context.requireHead()
            .close(context.changeId, ProposalCloseReason.RESOLVED, delta.proposalMetadata)
        val created = delta.results.map { context.newProposal(it) to it.citations }
        return LedgerPlan.of(closed to emptyList(), *created.toTypedArray())
    }
}

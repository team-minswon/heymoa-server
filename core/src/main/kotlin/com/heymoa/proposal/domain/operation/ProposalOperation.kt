package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

interface ProposalOperation {
    val name: String

    fun validate(delta: ProposalDelta, head: Proposal?): TranscriptAnalysisRejectReason?

    fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan
}

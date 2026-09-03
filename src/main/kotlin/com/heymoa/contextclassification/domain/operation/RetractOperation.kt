package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason

object RetractOperation : ProposalOperation {
    override val name = "RETRACT"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val results = 0..0
    override val citations = 0..ApplyLimits.MAX_CITATIONS

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().close(context.changeId, ContextCandidateCloseReason.RETRACTED, delta.proposalMetadata) to
            delta.citations,
    )
}

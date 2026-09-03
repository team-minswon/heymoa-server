package com.heymoa.contextclassification.domain.operation

object AmendOperation : ProposalOperation {
    override val name = "AMEND"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CONTENT, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val results = 0..0
    override val citations = 0..ApplyLimits.MAX_CITATIONS

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().revise(context.changeId, checkNotNull(delta.content), delta.proposalMetadata) to
            delta.citations,
    )
}

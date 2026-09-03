package com.heymoa.contextclassification.domain.operation

object CreateOperation : ProposalOperation {
    override val name = "CREATE"
    override val fields = setOf(DeltaField.KIND, DeltaField.CONTENT, DeltaField.CITATIONS)
    override val target = TargetRule.NONE
    override val results = 0..0
    override val citations = 0..ApplyLimits.MAX_CITATIONS

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan =
        LedgerPlan.of(context.newProposal(delta.draft()) to delta.citations)
}

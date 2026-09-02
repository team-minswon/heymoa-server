package com.heymoa.contextclassification.domain.operation

object ReaffirmOperation : ProposalOperation {
    override val name = "REAFFIRM"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val contentMustChange = false
    override val results = 0..0
    override val citations = CreateOperation.citations

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan =
        LedgerPlan(emptyList(), delta.citations.map { PlannedCitation(context.requireHead().key, it) })
}

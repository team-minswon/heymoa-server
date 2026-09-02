package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole

object CreateOperation : ProposalOperation {
    override val name = "CREATE"
    override val fields = setOf(DeltaField.KIND, DeltaField.CONTENT, DeltaField.CITATIONS)
    override val target = TargetRule.NONE
    override val contentMustChange = false
    override val results = 0..0
    override val citations = CitationRule(
        allowed = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFERENCES),
        requiredAll = setOf(ContextEvidenceRole.SUPPORTS),
        count = 1..3,
    )

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan =
        LedgerPlan.of(context.newProposal(delta.draft()) to delta.citations)
}

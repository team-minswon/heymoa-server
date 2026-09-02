package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole

object CorrectOperation : ProposalOperation {
    override val name = "CORRECT"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CONTENT, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val contentMustChange = true
    override val results = 0..0
    override val citations = CitationRule(
        allowed = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFUTES, ContextEvidenceRole.REFERENCES),
        requiredAll = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFUTES),
        count = 2..3,
    )

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().revise(context.changeId, checkNotNull(delta.content), delta.proposalMetadata) to
            delta.citations,
    )
}

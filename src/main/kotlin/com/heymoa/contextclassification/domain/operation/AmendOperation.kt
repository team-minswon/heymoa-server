package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole

object AmendOperation : ProposalOperation {
    override val name = "AMEND"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CONTENT, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val contentMustChange = true
    override val results = 0..0
    override val citations = CitationRule(
        allowed = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.CONDITIONS, ContextEvidenceRole.REFERENCES),
        requiredAny = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.CONDITIONS),
        count = 1..3,
    )

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().revise(context.changeId, checkNotNull(delta.content), delta.proposalMetadata) to
            delta.citations,
    )
}

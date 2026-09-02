package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextEvidenceRole

object RetractOperation : ProposalOperation {
    override val name = "RETRACT"
    override val fields = setOf(DeltaField.TARGET, DeltaField.CITATIONS)
    override val target = TargetRule.OPEN
    override val contentMustChange = false
    override val results = 0..0
    override val citations = CitationRule(allowed = setOf(ContextEvidenceRole.RETRACTS), count = 1..3)

    override fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan = LedgerPlan.of(
        context.requireHead().close(context.changeId, ContextCandidateCloseReason.RETRACTED, delta.proposalMetadata) to
            delta.citations,
    )
}

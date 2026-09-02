package com.heymoa.contextclassification.domain.operation

/** 연산 하나의 계약 규칙과 원장 효과. 등록은 [ProposalOperations] 가 한다. */
interface ProposalOperation {
    val name: String
    val fields: Set<DeltaField>
    val target: TargetRule
    val contentMustChange: Boolean
    val results: IntRange
    val citations: CitationRule

    fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan
}

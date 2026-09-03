package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextApplyRejectReason
import com.heymoa.contextclassification.domain.Proposal

/** 연산 하나의 요청 모양 검증과 원장 효과. 등록은 [ProposalOperations] 가 한다. */
interface ProposalOperation {
    val name: String

    /**
     * 이 연산에 맞는 요청인지 본다. [head] 는 대상이 있을 때 핸들러가 찾아 둔 현재 판이다.
     * 연산과 무관한 검증(대상 CAS, 크기 상한, 인용의 세그먼트·배치·중복)은 핸들러 몫이다.
     */
    fun validate(delta: ProposalDelta, head: Proposal?): ContextApplyRejectReason?

    fun plan(delta: ProposalDelta, context: LedgerPlanContext): LedgerPlan
}

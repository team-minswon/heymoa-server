package com.heymoa.proposal.domain

/**
 * 관계 사건의 종류. [opens] 는 접기 규칙이다 — 열거나(true) 닫거나(false), 이력으로만 남는다(null).
 * 사람 판단 보호 · 무효 뒤 재판정 금지 같은 의미 규칙은 heymoa-ai 몫이고 서버는 종류만 보고 접는다.
 */
enum class RelationEventType(val opens: Boolean?) {
    ASSERTED(true),
    INVALIDATED(false),
    WITHDRAWN(false),
    FLAGGED(null),
    DIFF_FOR_REVIEW(null),
}

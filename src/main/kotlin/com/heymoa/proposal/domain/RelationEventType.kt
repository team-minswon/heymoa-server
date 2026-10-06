package com.heymoa.proposal.domain

/**
 * 관계 사건의 종류입니다. [opens] 는 접기 규칙으로, 관계를 열거나(true) 닫거나(false) 이력으로만 남깁니다(null).
 * 사람 판단 보호나 무효 뒤 재판정 금지 같은 의미 규칙은 heymoa-ai 몫이고, 서버는 종류만 보고 접습니다.
 */
enum class RelationEventType(val opens: Boolean?) {
    ASSERTED(true),
    INVALIDATED(false),
    WITHDRAWN(false),
    FLAGGED(null),
    DIFF_FOR_REVIEW(null),
}

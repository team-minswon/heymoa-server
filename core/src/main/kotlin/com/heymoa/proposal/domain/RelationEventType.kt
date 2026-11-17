package com.heymoa.proposal.domain

enum class RelationEventType(val opens: Boolean?) {
    ASSERTED(true),
    INVALIDATED(false),
    WITHDRAWN(false),
    FLAGGED(null),
    DIFF_FOR_REVIEW(null),
}

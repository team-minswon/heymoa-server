package com.heymoa.proposal.domain

enum class RelationEventRejectReason {
    /** 끝점의 `(proposalId, revision)` 이 그 노트의 명제 이력에 없습니다. 현재 판인지는 보지 않습니다. */
    UNKNOWN_REVISION,

    /** 두 끝점이 같은 명제입니다. 확정 때 지식 관계로 옮길 수 없습니다. */
    SAME_PROPOSAL,
}

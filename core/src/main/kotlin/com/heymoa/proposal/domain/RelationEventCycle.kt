package com.heymoa.proposal.domain

/** 판정 바퀴 하나에 처음 돌려준 응답입니다. 같은 바퀴가 다시 오면 이것을 그대로 돌려줍니다. */
class RelationEventCycle(val id: Id, val results: String) {
    data class Id(val noteId: String, val cycleKey: String)
}

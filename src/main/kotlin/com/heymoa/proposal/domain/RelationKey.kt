package com.heymoa.proposal.domain

/** 관계 하나를 가리키는 키입니다. 접기는 이 키마다 마지막으로 열거나 닫은 사건을 봅니다. */
data class RelationKey(val sourceProposalId: String, val targetProposalId: String, val kind: String) {
    companion object {
        /** 오래된 순서의 사건을 접어, 지금 열린 관계마다 그 관계를 연 사건을 냅니다. 연 순서를 지킵니다. */
        fun open(events: List<RelationEvent>): List<RelationEvent> {
            val latest = linkedMapOf<RelationKey, RelationEvent>()
            events.filter { it.type.opens != null }.forEach { latest[it.relationKey] = it }
            return latest.values.filter { it.type.opens == true }.sortedBy { it.sequence }
        }
    }
}

package com.heymoa.proposal.domain

class RelationEventCycle(val id: Id, val results: String) {
    data class Id(val noteId: String, val cycleKey: String)
}

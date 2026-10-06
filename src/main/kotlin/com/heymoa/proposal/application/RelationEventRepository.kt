package com.heymoa.proposal.application

import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventCycle

interface RelationEventRepository {
    fun saveAll(events: List<RelationEvent>)

    /** 노트의 마지막 순번입니다. 사건이 없으면 0 입니다. 노트 잠금 안에서만 부릅니다. */
    fun lastSequence(noteId: String): Long

    fun findCycle(noteId: String, cycleKey: String): RelationEventCycle?

    fun saveCycle(cycle: RelationEventCycle)
}

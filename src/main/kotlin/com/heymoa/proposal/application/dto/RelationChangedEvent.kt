package com.heymoa.proposal.application.dto

import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.proposal.domain.RelationKey
import java.time.Instant

/** 덧붙이기로 열림 · 닫힘이 정해진 관계 키들. 화면은 받으면 현재 관계를 다시 읽는다. */
data class RelationChangedEvent(override val noteId: String, val occurredAt: Instant, val relations: List<Change>) :
    NoteTopicEvent {
    data class Change(val key: RelationKey, val open: Boolean)
}

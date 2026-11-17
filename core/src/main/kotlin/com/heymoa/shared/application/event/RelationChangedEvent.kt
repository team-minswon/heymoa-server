package com.heymoa.shared.application.event

import com.heymoa.shared.domain.RelationKey
import java.time.Instant

data class RelationChangedEvent(override val noteId: String, val occurredAt: Instant, val relations: List<Change>) :
    NoteTopicEvent {
    data class Change(val key: RelationKey, val open: Boolean)
}

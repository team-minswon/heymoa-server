package com.heymoa.contextclassification.application.dto

import com.heymoa.note.application.event.NoteTopicEvent
import java.time.Instant

data class ProposalChangedEvent(
    val eventId: String,
    override val noteId: String,
    val changeOrdinal: Int,
    val occurredAt: Instant,
    val proposal: ProposalRevisionProjection,
) : NoteTopicEvent

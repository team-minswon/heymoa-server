package com.heymoa.contextclassification.application.dto

import com.heymoa.note.application.event.NoteTopicEvent
import java.time.Instant

data class TranscriptAnalysisRunAppliedEvent(
    val eventId: String,
    override val noteId: String,
    val occurredAt: Instant,
    val range: TranscriptAnalysisRunRangeProjection,
) : NoteTopicEvent

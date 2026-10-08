package com.heymoa.shared.application.event

import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import java.time.Instant

data class TranscriptAnalysisRunAppliedEvent(
    override val noteId: String,
    val occurredAt: Instant,
    val range: TranscriptAnalysisRunRangeProjection,
) : NoteTopicEvent

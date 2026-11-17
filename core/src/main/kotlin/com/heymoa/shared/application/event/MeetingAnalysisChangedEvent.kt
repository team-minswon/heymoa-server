package com.heymoa.shared.application.event

import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import java.time.Instant

data class MeetingAnalysisChangedEvent(
    override val noteId: String,
    val occurredAt: Instant,
    val flow: MeetingAnalysisFlow,
) : NoteTopicEvent

package com.heymoa.shared.application.event

import com.heymoa.shared.application.dto.ProposalRevisionProjection
import java.time.Instant

data class ProposalChangedEvent(
    override val noteId: String,
    val occurredAt: Instant,
    val proposal: ProposalRevisionProjection,
) : NoteTopicEvent

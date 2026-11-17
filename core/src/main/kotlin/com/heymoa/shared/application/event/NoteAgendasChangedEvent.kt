package com.heymoa.shared.application.event

import java.time.Instant

data class NoteAgendasChangedEvent(override val noteId: String, val occurredAt: Instant) : NoteTopicEvent

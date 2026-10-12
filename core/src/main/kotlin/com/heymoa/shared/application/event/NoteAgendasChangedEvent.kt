package com.heymoa.shared.application.event

import java.time.Instant

/** 노트의 안건 목록이 바뀌었습니다. 화면은 받으면 안건을 다시 읽습니다. */
data class NoteAgendasChangedEvent(override val noteId: String, val occurredAt: Instant) : NoteTopicEvent

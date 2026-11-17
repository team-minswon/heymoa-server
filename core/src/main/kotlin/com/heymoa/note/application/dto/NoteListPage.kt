package com.heymoa.note.application.dto

import java.time.Instant

data class NoteListCursor(val sortedAt: Instant, val noteId: String)

data class NoteListPage(val notes: List<NoteListProjection>, val hasMore: Boolean, val nextCursor: NoteListCursor?)

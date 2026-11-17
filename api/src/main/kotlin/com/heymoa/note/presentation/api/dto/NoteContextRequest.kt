package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.domain.Note

/** 둘 다 통째로 바뀝니다 — 생략하거나 비우면 지워집니다. */
data class NoteContextRequest(
    @field:TrimmedSize(max = Note.MAX_CONTEXT_TOPIC_LENGTH)
    val topic: String? = null,
    @field:TrimmedSize(max = Note.MAX_CONTEXT_BACKGROUND_LENGTH)
    val background: String? = null,
)

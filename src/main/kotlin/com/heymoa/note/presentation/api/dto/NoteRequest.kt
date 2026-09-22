package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.domain.Note

data class NoteRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Note.MAX_TITLE_LENGTH)
    val title: String,
)

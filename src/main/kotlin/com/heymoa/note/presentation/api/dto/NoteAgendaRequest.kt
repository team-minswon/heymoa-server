package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.domain.NoteAgenda

data class NoteAgendaRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = NoteAgenda.MAX_CONTENT_LENGTH)
    val content: String,
)

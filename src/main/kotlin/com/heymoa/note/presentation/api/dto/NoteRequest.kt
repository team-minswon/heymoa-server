package com.heymoa.note.presentation.api.dto

import com.heymoa.note.domain.Note
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class NoteRequest(
    @field:NotBlank
    @field:Size(max = Note.MAX_TITLE_LENGTH)
    val title: String,
)

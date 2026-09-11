package com.heymoa.note.presentation.api.dto

import jakarta.validation.constraints.NotBlank

data class NoteAgendaRequest(@field:NotBlank val content: String)

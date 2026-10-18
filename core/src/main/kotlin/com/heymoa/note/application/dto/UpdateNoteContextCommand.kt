package com.heymoa.note.application.dto

data class UpdateNoteContextCommand(
    val userId: String,
    val noteId: String,
    val topic: String?,
    val background: String?,
)

package com.heymoa.note.application.dto

data class UpdateNoteCommand(
    val userId: String,
    val noteId: String,
    val title: String,
)

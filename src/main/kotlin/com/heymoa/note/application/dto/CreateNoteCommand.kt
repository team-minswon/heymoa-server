package com.heymoa.note.application.dto

data class CreateNoteCommand(
    val userId: String,
    val projectId: String,
    val title: String,
)

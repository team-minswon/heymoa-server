package com.heymoa.note.application.dto

data class ReplaceNoteParticipantsCommand(
    val userId: String,
    val noteId: String,
    val participantUserIds: List<String>,
    val expectedUserIds: List<String>? = null,
)

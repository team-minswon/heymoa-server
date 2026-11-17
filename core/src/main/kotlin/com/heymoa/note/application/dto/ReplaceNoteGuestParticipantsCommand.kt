package com.heymoa.note.application.dto

data class ReplaceNoteGuestParticipantsCommand(
    val userId: String,
    val noteId: String,
    val guestIds: List<String>,
    val expectedGuestIds: List<String>? = null,
)

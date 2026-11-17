package com.heymoa.note.application.dto

sealed interface NoteResultMailAudience {
    data class NoteParticipants(val expectedUserIds: List<String>) : NoteResultMailAudience

    data class Users(val userIds: List<String>) : NoteResultMailAudience
}

data class SendNoteResultMailCommand(
    val userId: String,
    val noteId: String,
    val audience: NoteResultMailAudience,
    val subject: String,
    val body: String,
)

data class NoteResultMailResult(val mailId: String, val recipientUserIds: List<String>)

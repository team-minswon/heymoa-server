package com.heymoa.note.application.dto

data class NoteParticipantInfo(
    val participantId: String,
    val userId: String?,
    val guestId: String?,
    val name: String,
    val email: String?,
    val image: String?,
)

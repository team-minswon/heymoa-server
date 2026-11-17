package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.NoteParticipantProjection
import com.querydsl.core.annotations.QueryProjection

data class NoteParticipantRow @QueryProjection constructor(
    val participantId: String,
    val noteId: String,
    val userId: String?,
    val guestId: String?,
    val userName: String?,
    val guestName: String?,
    val email: String?,
    val image: String?,
) {
    fun toProjection(): NoteParticipantProjection = NoteParticipantProjection(
        participantId = participantId,
        noteId = noteId,
        userId = userId,
        guestId = guestId,
        userName = userName,
        guestName = guestName,
        email = email,
        image = image,
    )
}

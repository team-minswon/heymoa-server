package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.NoteParticipantProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [NoteParticipantProjection] 으로 나간다. */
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

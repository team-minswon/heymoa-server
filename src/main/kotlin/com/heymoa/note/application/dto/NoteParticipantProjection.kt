package com.heymoa.note.application.dto

import com.querydsl.core.annotations.QueryProjection

data class NoteParticipantProjection @QueryProjection constructor(
    val noteId: String,
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
) {
    fun toInfo(): NoteUserInfo = NoteUserInfo(userId, name, email, image)
}

package com.heymoa.note.application.dto

data class NoteParticipantProjection(
    val participantId: String,
    val noteId: String,
    val userId: String?,
    val guestId: String?,
    val userName: String?,
    val guestName: String?,
    val email: String?,
    val image: String?,
) {
    fun toInfo(): NoteParticipantInfo = NoteParticipantInfo(
        participantId = participantId,
        userId = userId,
        guestId = guestId,
        name = requireNotNull(userName ?: guestName) { "참여자 이름이 없습니다: participantId=$participantId" },
        email = email,
        image = image,
    )
}

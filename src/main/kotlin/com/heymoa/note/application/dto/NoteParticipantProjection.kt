package com.heymoa.note.application.dto

import com.querydsl.core.annotations.QueryProjection

data class NoteParticipantProjection @QueryProjection constructor(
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
        // 주인이 정확히 하나라는 불변식(도메인 init + ck_note_participants_identity)이 깨졌을
        // 때만 둘 다 비고, 그때는 이름 없는 참여자를 조용히 그리는 것보다 터지는 편이 낫다.
        name = requireNotNull(userName ?: guestName) { "참여자 이름이 없습니다: participantId=$participantId" },
        email = email,
        image = image,
    )
}

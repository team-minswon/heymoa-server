package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteParticipantInfo

/** 계정 없는 참여자는 [userId]·[email]·[image] 가 비고 [guestId] 가 채워집니다. [participantId] 가 화자 지정의 대상입니다. */
data class NoteParticipantResponse(
    val participantId: String,
    val userId: String?,
    val guestId: String?,
    val name: String,
    val email: String?,
    val image: String?,
) {
    companion object {
        fun from(info: NoteParticipantInfo): NoteParticipantResponse = NoteParticipantResponse(
            participantId = info.participantId,
            userId = info.userId,
            guestId = info.guestId,
            name = info.name,
            email = info.email,
            image = info.image,
        )
    }
}

package com.heymoa.note.application.dto

import com.querydsl.core.annotations.QueryProjection

data class NoteParticipantProjection @QueryProjection constructor(
    val noteId: String,
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
) {
    fun toInfo(): NoteParticipantInfo = NoteParticipantInfo(userId, name, email, image)
}

/**
 * `MeetingStartedBy`(userId + name)와 달리 email·image까지 담는다.
 * web이 아바타에 hover했을 때 이름과 이메일을 띄우고, 프로필 이미지를 아바타에 쓰기 때문이다.
 */
data class NoteParticipantInfo(val userId: String, val name: String, val email: String, val image: String?)

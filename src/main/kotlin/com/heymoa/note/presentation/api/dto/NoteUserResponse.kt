package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteUserInfo

/** 회의 시작자. 언제나 계정 사용자입니다 — 참여자는 [NoteParticipantResponse]가 따로 그립니다. */
data class NoteUserResponse(val userId: String, val name: String, val email: String, val image: String?) {
    companion object {
        fun from(info: NoteUserInfo): NoteUserResponse =
            NoteUserResponse(info.userId, info.name, info.email, info.image)
    }
}

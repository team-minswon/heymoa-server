package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteUserInfo

/** 참여자와 회의 시작자가 같이 씁니다 — 둘 다 사람이고, 화면은 둘을 같은 아바타로 그립니다. */
data class NoteUserResponse(val userId: String, val name: String, val email: String, val image: String?) {
    companion object {
        fun from(info: NoteUserInfo): NoteUserResponse =
            NoteUserResponse(info.userId, info.name, info.email, info.image)
    }
}

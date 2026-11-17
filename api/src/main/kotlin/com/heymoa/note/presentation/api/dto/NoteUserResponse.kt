package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteUserInfo

data class NoteUserResponse(val userId: String, val name: String, val email: String, val image: String?) {
    companion object {
        fun from(info: NoteUserInfo): NoteUserResponse =
            NoteUserResponse(info.userId, info.name, info.email, info.image)
    }
}

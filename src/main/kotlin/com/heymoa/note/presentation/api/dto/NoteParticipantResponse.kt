package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteParticipantInfo

data class NoteParticipantResponse(val userId: String, val name: String, val email: String, val image: String?) {
    companion object {
        fun from(info: NoteParticipantInfo): NoteParticipantResponse =
            NoteParticipantResponse(info.userId, info.name, info.email, info.image)
    }
}

data class NoteParticipantListResponse(val participants: List<NoteParticipantResponse>)

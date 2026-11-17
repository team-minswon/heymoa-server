package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.CreatedNoteGuestParticipant

data class CreatedNoteGuestParticipantResponse(
    val participantId: String,
    val participants: List<NoteParticipantResponse>,
) {
    companion object {
        fun from(created: CreatedNoteGuestParticipant) = CreatedNoteGuestParticipantResponse(
            participantId = created.participantId,
            participants = created.participants.map(NoteParticipantResponse::from),
        )
    }
}

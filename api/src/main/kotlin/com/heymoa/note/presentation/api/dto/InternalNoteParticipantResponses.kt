package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.CreatedNoteGuestParticipant
import com.heymoa.note.application.dto.NoteParticipantInfo

data class InternalNoteParticipantListResponse(val participants: List<InternalNoteResponse.Participant>) {
    companion object {
        fun from(participants: List<NoteParticipantInfo>) =
            InternalNoteParticipantListResponse(participants.map(InternalNoteResponse.Participant::from))
    }
}

data class InternalCreatedNoteGuestParticipantResponse(
    val participantId: String,
    val participants: List<InternalNoteResponse.Participant>,
) {
    companion object {
        fun from(created: CreatedNoteGuestParticipant) = InternalCreatedNoteGuestParticipantResponse(
            created.participantId,
            created.participants.map(InternalNoteResponse.Participant::from),
        )
    }
}

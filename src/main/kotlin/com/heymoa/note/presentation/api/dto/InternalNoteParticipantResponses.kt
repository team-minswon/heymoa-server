package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.CreatedNoteGuestParticipant
import com.heymoa.note.application.dto.NoteParticipantInfo

/** 에이전트용 회의 참여자 목록입니다. 공개 [NoteParticipantListResponse] 와 달리 `email` 이 없습니다. */
data class InternalNoteParticipantListResponse(val participants: List<InternalNoteResponse.Participant>) {
    companion object {
        fun from(participants: List<NoteParticipantInfo>) =
            InternalNoteParticipantListResponse(participants.map(InternalNoteResponse.Participant::from))
    }
}

/** 에이전트용 임시 참여자 생성 결과입니다. 공개 [CreatedNoteGuestParticipantResponse] 와 달리 `email` 이 없습니다. */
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

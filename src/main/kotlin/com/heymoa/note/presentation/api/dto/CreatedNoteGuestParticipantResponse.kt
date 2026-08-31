package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.CreatedNoteGuestParticipant

/**
 * 임시 참여자를 만든 결과.
 *
 * **참여자 전원과 함께 「방금 만든 사람」을 짚어 준다.** 목록만 주면 화면이 이름으로
 * 되찾아야 하는데, 같은 이름을 막지 않는 것이 이 기능의 규칙이라(동명이인이 정상 입력)
 * 그 사이 다른 사람이 같은 이름을 더하면 **엉뚱한 참여 기록에 화자가 붙는다.**
 *
 * 목록도 그대로 준다 — 만들자마자 참석자 줄을 다시 그려야 하고, 그것만으로 부족한 것이
 * 위 한 값이다.
 */
data class CreatedNoteGuestParticipantResponse(
    /** 방금 만든 참여 기록의 13자리 TSID. 화자 지정이 가리키는 값이다. */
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

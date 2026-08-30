package com.heymoa.note.application.dto

/**
 * 임시 참여자를 만든 결과.
 *
 * **참여자 전원과 함께 「방금 만든 사람」을 짚어 준다.** 목록만 주면 부르는 쪽이 이름으로
 * 되찾아야 하는데, 같은 이름을 막지 않는 것이 이 기능의 규칙이라(동명이인이 정상 입력)
 * 그 사이 다른 사람이 같은 이름을 더하면 **엉뚱한 참여 기록에 화자가 붙는다.**
 */
data class CreatedNoteGuestParticipant(
    /** 방금 만든 참여 기록. 화자 지정이 가리키는 값이다. */
    val participantId: String,
    val participants: List<NoteParticipantInfo>,
)

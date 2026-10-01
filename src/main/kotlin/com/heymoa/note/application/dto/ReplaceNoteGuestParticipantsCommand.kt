package com.heymoa.note.application.dto

/** [expectedGuestIds] 는 이 목록을 만든 화면이 본 임시 참여자다. 없으면 비교하지 않는다 (APP-777). */
data class ReplaceNoteGuestParticipantsCommand(
    val userId: String,
    val noteId: String,
    val guestIds: List<String>,
    val expectedGuestIds: List<String>? = null,
)

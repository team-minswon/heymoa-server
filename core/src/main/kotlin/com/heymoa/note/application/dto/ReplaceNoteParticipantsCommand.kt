package com.heymoa.note.application.dto

/** [expectedUserIds] 는 이 목록을 만든 화면이 본 참여자다. 없으면 비교하지 않는다 (APP-777). */
data class ReplaceNoteParticipantsCommand(
    val userId: String,
    val noteId: String,
    val participantUserIds: List<String>,
    val expectedUserIds: List<String>? = null,
)

package com.heymoa.note.application.dto

/** 받는 사람 지정 방식. 이메일 주소가 아니라 userId 로만 지정합니다. */
sealed interface NoteResultMailAudience {
    /** 그 노트 참석자 중 워크스페이스 멤버 전원. [expectedUserIds] 는 승인 카드에 보인 명단입니다. */
    data class NoteParticipants(val expectedUserIds: List<String>) : NoteResultMailAudience

    data class Users(val userIds: List<String>) : NoteResultMailAudience
}

data class SendNoteResultMailCommand(
    val userId: String,
    val noteId: String,
    val audience: NoteResultMailAudience,
    val subject: String,
    val body: String,
)

data class NoteResultMailResult(val mailId: String, val recipientUserIds: List<String>)

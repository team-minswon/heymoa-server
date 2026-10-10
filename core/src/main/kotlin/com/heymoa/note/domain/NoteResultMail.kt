package com.heymoa.note.domain

import com.heymoa.shared.domain.singleLine

/**
 * 에이전트가 요청자 이름으로 보내는 회의 결과 메일입니다. 받는 사람은 [NoteResultMailRecipient] 가 가집니다.
 *
 * JPA 를 모르는 도메인 모델입니다. 매핑은 영속 모듈의 `NoteResultMailEntity` 가 하고, 추가만 합니다. [id] 는 저장 전에는 비어 있습니다.
 */
class NoteResultMail private constructor(
    val id: String?,
    val noteId: String,
    val workspaceId: String,
    val requestedBy: String,
    val subject: String,
    val body: String,
) {
    init {
        require(subject.isNotEmpty() && subject.length <= MAX_SUBJECT_LENGTH) { "메일 제목이 비었거나 깁니다." }
        require(body.isNotBlank() && body.length <= MAX_BODY_LENGTH) { "메일 본문이 비었거나 깁니다." }
    }

    companion object {
        const val MAX_SUBJECT_LENGTH = 200
        const val MAX_BODY_LENGTH = 10_000

        /** 한 메일의 받는 사람 상한입니다. 요청 DTO 가 이 값으로 막습니다. */
        const val MAX_RECIPIENTS = 200

        /** 제목은 헤더로 나가므로 줄바꿈을 접습니다. */
        fun create(noteId: String, workspaceId: String, requestedBy: String, subject: String, body: String) =
            NoteResultMail(null, noteId, workspaceId, requestedBy, singleLine(subject), body)

        /** 저장된 행에서 되살립니다. 영속 모듈의 매핑만 부릅니다. */
        fun restore(
            id: String,
            noteId: String,
            workspaceId: String,
            requestedBy: String,
            subject: String,
            body: String,
        ) = NoteResultMail(id, noteId, workspaceId, requestedBy, subject, body)
    }
}

package com.heymoa.note.domain

import com.heymoa.shared.domain.singleLine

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

        const val MAX_RECIPIENTS = 200

        fun create(noteId: String, workspaceId: String, requestedBy: String, subject: String, body: String) =
            NoteResultMail(null, noteId, workspaceId, requestedBy, singleLine(subject), body)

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

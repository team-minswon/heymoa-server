package com.heymoa.note.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 에이전트가 요청자 이름으로 보내는 회의 결과 메일. 받는 사람은 [NoteResultMailRecipient] 가 가진다. */
@Entity
@Table(name = "note_result_mails")
class NoteResultMail private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(length = MAX_SUBJECT_LENGTH, nullable = false, updatable = false) val subject: String,
    @Column(columnDefinition = "text", nullable = false, updatable = false) val body: String,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    init {
        require(subject.isNotEmpty() && subject.length <= MAX_SUBJECT_LENGTH) { "메일 제목이 비었거나 깁니다." }
        require(body.isNotBlank() && body.length <= MAX_BODY_LENGTH) { "메일 본문이 비었거나 깁니다." }
    }

    companion object {
        const val MAX_SUBJECT_LENGTH = 200
        const val MAX_BODY_LENGTH = 10_000

        /** 제목은 헤더로 나가므로 줄바꿈을 접는다. */
        fun create(noteId: String, workspaceId: String, requestedBy: String, subject: String, body: String) =
            NoteResultMail(noteId, workspaceId, requestedBy, singleLine(subject), body)
    }
}

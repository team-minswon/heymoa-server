package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.NoteResultMail
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 회의 결과 메일 한 통의 JPA 매핑입니다. 추가만 하므로 `reflect` 가 없습니다. 도메인 모델은 [NoteResultMail] 입니다. */
@Entity
@Table(name = "note_result_mails")
class NoteResultMailEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(length = NoteResultMail.MAX_SUBJECT_LENGTH, nullable = false, updatable = false) val subject: String,
    @Column(columnDefinition = "text", nullable = false, updatable = false) val body: String,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    fun toDomain(): NoteResultMail = NoteResultMail.restore(
        id = requireNotNull(id) { "저장되지 않은 결과 메일 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        workspaceId = workspaceId,
        requestedBy = requestedBy,
        subject = subject,
        body = body,
    )

    companion object {
        fun from(mail: NoteResultMail): NoteResultMailEntity =
            NoteResultMailEntity(mail.noteId, mail.workspaceId, mail.requestedBy, mail.subject, mail.body)
    }
}

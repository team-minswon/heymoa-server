package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailInclude
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 회의록 공유 메일 한 통의 JPA 매핑입니다. 추가만 하므로 `reflect` 가 없습니다. 도메인 모델은 [NoteShareMail] 입니다.
 * 붙임 종류는 기록용이라 쉼표로 이은 한 열에 둡니다.
 */
@Entity
@Table(name = "note_share_mails")
class NoteShareMailEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(length = Note.MAX_TITLE_LENGTH, nullable = false, updatable = false) val noteTitle: String,
    @Column(nullable = false, updatable = false) val meetingAt: Instant,
    @Column(length = 100, nullable = false, updatable = false) val objectKey: String,
    @Column(length = 64, nullable = false, updatable = false) val fileSha256: String,
    @Column(nullable = false, updatable = false) val recipientCount: Int,
    @Column(length = 100, nullable = false, updatable = false) val includes: String,
    @Column(columnDefinition = "text", updatable = false) val message: String?,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    fun toDomain(): NoteShareMail = NoteShareMail.restore(
        id = requireNotNull(id) { "저장되지 않은 공유 메일 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        workspaceId = workspaceId,
        requestedBy = requestedBy,
        noteTitle = noteTitle,
        meetingAt = meetingAt,
        objectKey = objectKey,
        fileSha256 = fileSha256,
        recipientCount = recipientCount,
        includes = includes.split(",").filter { it.isNotEmpty() }.map(NoteShareMailInclude::valueOf).toSet(),
        message = message,
        createdAt = createdAt,
    )

    companion object {
        fun from(mail: NoteShareMail): NoteShareMailEntity = NoteShareMailEntity(
            mail.noteId,
            mail.workspaceId,
            mail.requestedBy,
            mail.noteTitle,
            mail.meetingAt,
            mail.objectKey,
            mail.fileSha256,
            mail.recipientCount,
            mail.includes.map { it.name }.sorted().joinToString(","),
            mail.message,
        )
    }
}

package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "note_participants")
class NoteParticipant private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 13, nullable = false)
    val userId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
    }

    companion object {
        fun of(noteId: String, userId: String): NoteParticipant = NoteParticipant(noteId, userId)
    }
}

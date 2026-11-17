package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.NoteParticipant
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "note_participants")
class NoteParticipantEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13)
    var userId: String? = null
        protected set

    @Column(length = 13)
    var guestId: String? = null
        protected set

    fun reflect(participant: NoteParticipant) {
        userId = participant.userId
        guestId = participant.guestId
    }

    fun toDomain(): NoteParticipant = NoteParticipant.restore(
        id = requireNotNull(id) { "저장되지 않은 참여 기록 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        userId = userId,
        guestId = guestId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(participant: NoteParticipant): NoteParticipantEntity =
            NoteParticipantEntity(participant.noteId).also { it.reflect(participant) }
    }
}

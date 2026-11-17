package com.heymoa.diarization.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.diarization.domain.SpeakerAssignment
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "speaker_assignments")
class SpeakerAssignmentEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 8, nullable = false)
    val speakerLabel: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13)
    var participantId: String? = null
        protected set

    @Column(length = 13, nullable = false)
    var editedByUserId: String = ""
        protected set

    fun reflect(assignment: SpeakerAssignment) {
        participantId = assignment.participantId
        editedByUserId = assignment.editedByUserId
    }

    fun toDomain(): SpeakerAssignment = SpeakerAssignment.restore(
        id = requireNotNull(id) { "저장되지 않은 화자 지정 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        speakerLabel = speakerLabel,
        participantId = participantId,
        editedByUserId = editedByUserId,
    )

    companion object {
        fun from(assignment: SpeakerAssignment): SpeakerAssignmentEntity =
            SpeakerAssignmentEntity(assignment.noteId, assignment.speakerLabel).also { it.reflect(assignment) }
    }
}

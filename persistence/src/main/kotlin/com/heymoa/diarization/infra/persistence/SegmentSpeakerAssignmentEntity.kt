package com.heymoa.diarization.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "segment_speaker_assignments")
class SegmentSpeakerAssignmentEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 13, nullable = false)
    val segmentId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13, nullable = false)
    var participantId: String = ""
        protected set

    @Column(length = 13, nullable = false)
    var editedByUserId: String = ""
        protected set

    fun reflect(assignment: SegmentSpeakerAssignment) {
        participantId = assignment.participantId
        editedByUserId = assignment.editedByUserId
    }

    fun toDomain(): SegmentSpeakerAssignment = SegmentSpeakerAssignment.restore(
        id = requireNotNull(id) { "저장되지 않은 발화 화자 지정 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        segmentId = segmentId,
        participantId = participantId,
        editedByUserId = editedByUserId,
    )

    companion object {
        fun from(assignment: SegmentSpeakerAssignment): SegmentSpeakerAssignmentEntity =
            SegmentSpeakerAssignmentEntity(assignment.noteId, assignment.segmentId).also { it.reflect(assignment) }
    }
}

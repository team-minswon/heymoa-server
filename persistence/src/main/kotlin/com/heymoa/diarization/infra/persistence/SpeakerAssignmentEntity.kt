package com.heymoa.diarization.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.diarization.domain.SpeakerAssignment
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 사람이 화자 라벨에 참석자를 붙인 것의 JPA 매핑이다. 규칙은 도메인 모델 [SpeakerAssignment] 이 갖는다. */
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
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

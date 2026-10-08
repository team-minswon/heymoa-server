package com.heymoa.diarization.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.diarization.domain.DiarizationTurn
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 화자 분리 turn 의 JPA 매핑이다. 한 번 넣으면 바뀌지 않아 `from`·`toDomain()` 만 갖는다. */
@Entity
@Table(name = "diarization_turns")
class DiarizationTurnEntity private constructor(
    @Column(length = 13, nullable = false)
    val diarizationJobId: String,
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 8, nullable = false)
    val speakerLabel: String,
    @Column(nullable = false)
    val startedAtMs: Long,
    @Column(nullable = false)
    val endedAtMs: Long,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): DiarizationTurn = DiarizationTurn.restore(
        id = requireNotNull(id) { "저장되지 않은 turn 엔티티는 도메인 모델로 옮길 수 없습니다" },
        diarizationJobId = diarizationJobId,
        noteId = noteId,
        speakerLabel = speakerLabel,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
    )

    companion object {
        fun from(turn: DiarizationTurn): DiarizationTurnEntity = DiarizationTurnEntity(
            turn.diarizationJobId,
            turn.noteId,
            turn.speakerLabel,
            turn.startedAtMs,
            turn.endedAtMs,
        )
    }
}

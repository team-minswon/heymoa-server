package com.heymoa.transcription.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.transcription.domain.TranscriptGap
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 전사 공백의 JPA 매핑이다. 규칙(늘리기)은 도메인 모델 [TranscriptGap] 이 갖고, 여기는 열과 영속 의미만 안다. */
@Entity
@Table(name = "transcript_gaps")
class TranscriptGapEntity private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    @Column(nullable = false)
    val epoch: Int,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    val kind: TranscriptGap.Kind,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false)
    var startedAtMs: Long = 0
        protected set

    @Column(nullable = false)
    var endedAtMs: Long = 0
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 늘어나는 양 끝이다. */
    fun reflect(gap: TranscriptGap) {
        startedAtMs = gap.startedAtMs
        endedAtMs = gap.endedAtMs
    }

    fun toDomain(): TranscriptGap = TranscriptGap.restore(
        id = requireNotNull(id) { "저장되지 않은 공백 엔티티는 도메인 모델로 옮길 수 없습니다" },
        transcriptionSessionId = transcriptionSessionId,
        epoch = epoch,
        kind = kind,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(gap: TranscriptGap): TranscriptGapEntity =
            TranscriptGapEntity(gap.transcriptionSessionId, gap.epoch, gap.kind).also { it.reflect(gap) }
    }
}

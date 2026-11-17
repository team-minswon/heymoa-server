package com.heymoa.transcription.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.DynamicUpdate
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "transcript_segments")
@DynamicUpdate
class TranscriptSegmentEntity private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(nullable = false)
    val sequence: Long,
    @Column(nullable = false, columnDefinition = "TEXT")
    val text: String,
    @Column(nullable = false)
    val startedAtMs: Long,
    @Column(nullable = false)
    val endedAtMs: Long,
    @Column(columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    val tokens: String?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 8)
    var speakerLabel: String? = null
        protected set

    fun reflect(segment: TranscriptSegment) {
        speakerLabel = segment.speakerLabel
    }

    fun toDomain(): TranscriptSegment = TranscriptSegment.restore(
        id = requireNotNull(id) { "저장되지 않은 발화 엔티티는 도메인 모델로 옮길 수 없습니다" },
        transcriptionSessionId = transcriptionSessionId,
        noteId = noteId,
        sequence = sequence,
        text = text,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        speakerLabel = speakerLabel,
        tokens = tokens,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(segment: TranscriptSegment): TranscriptSegmentEntity = TranscriptSegmentEntity(
            segment.transcriptionSessionId,
            segment.noteId,
            segment.sequence,
            segment.text,
            segment.startedAtMs,
            segment.endedAtMs,
            segment.tokens,
        ).also { it.reflect(segment) }
    }
}

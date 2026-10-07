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

/**
 * 확정 발화의 JPA 매핑이다. 규칙은 도메인 모델 [TranscriptSegment] 이 갖고, 여기는 열과 영속 의미만 안다.
 *
 * `@DynamicUpdate` 는 화자를 붙일 때 행마다 text 와 tokens jsonb 를 다시 보내지 않으려는 것이다. 바뀌는 열은
 * `speaker_label` 하나이고 [reflect] 가 그것만 옮기므로, 모델을 `save` 해도 본문·토큰 열은 UPDATE 에 실리지 않는다.
 */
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 화자 라벨 하나다. */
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

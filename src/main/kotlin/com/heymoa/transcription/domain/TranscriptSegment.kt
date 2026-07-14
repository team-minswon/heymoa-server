package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "transcript_segments")
class TranscriptSegment private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    @Column(nullable = false)
    val sequence: Long,
    text: String,
    @Column
    val startedAtMs: Long?,
    @Column
    val endedAtMs: Long?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, columnDefinition = "TEXT")
    val text: String = text.trim()

    init {
        val startedAtMs = this.startedAtMs
        val endedAtMs = this.endedAtMs

        require(transcriptionSessionId.length == 13) { "전사 세션 ID는 13자리여야 합니다." }
        require(sequence > 0) { "전사 순서는 양수여야 합니다." }
        require(this.text.isNotEmpty()) { "확정 전사 본문은 비어 있을 수 없습니다." }
        require(startedAtMs == null || startedAtMs >= 0) { "시작 시각은 음수일 수 없습니다." }
        require(endedAtMs == null || endedAtMs >= 0) { "종료 시각은 음수일 수 없습니다." }
        require(startedAtMs == null || endedAtMs == null || endedAtMs >= startedAtMs) {
            "종료 시각은 시작 시각보다 빠를 수 없습니다."
        }
    }

    companion object {
        fun create(
            transcriptionSessionId: String,
            sequence: Long,
            text: String,
            startedAtMs: Long?,
            endedAtMs: Long?,
        ): TranscriptSegment = TranscriptSegment(
            transcriptionSessionId,
            sequence,
            text,
            startedAtMs,
            endedAtMs,
        )
    }
}

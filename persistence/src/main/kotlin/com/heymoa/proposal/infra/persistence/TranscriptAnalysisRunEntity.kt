package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/**
 * apply 요청 한 건의 JPA 매핑이다. 규칙은 도메인 모델 [TranscriptAnalysisRun] 이 갖는다.
 *
 * 행을 처음 넣는 것은 `ON CONFLICT DO NOTHING` 네이티브 INSERT(`insertIfAbsent`)라 이 엔티티는 읽고 종결·발행 값을 반영하는 데만 쓴다.
 */
@Entity
@Table(name = "transcript_analysis_runs")
class TranscriptAnalysisRunEntity private constructor(
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val id: String,
    @Column(name = "note_id", length = 13, nullable = false, updatable = false)
    val noteId: String,
    @Column(name = "start_sequence", nullable = false, updatable = false)
    val startSequence: Long,
    @Column(name = "end_sequence", nullable = false, updatable = false)
    val endSequence: Long,
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "drop_reasons", columnDefinition = "text[]", nullable = false, updatable = false)
    val dropReasons: List<String>,
) : AuditableJpaEntity() {
    @Column(name = "rejection_reason", length = 64)
    var rejectionReason: String? = null
        protected set

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    @Column
    var completionOrder: Long? = null
        protected set

    @Column(name = "published_at")
    var publishedAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
    fun reflect(run: TranscriptAnalysisRun) {
        rejectionReason = run.rejectionReason
        completedAt = run.completedAt
        completionOrder = run.completionOrder
        publishedAt = run.publishedAt
    }

    fun toDomain(): TranscriptAnalysisRun = TranscriptAnalysisRun.restore(
        id = id,
        noteId = noteId,
        startSequence = startSequence,
        endSequence = endSequence,
        dropReasons = dropReasons,
        rejectionReason = rejectionReason,
        completedAt = completedAt,
        completionOrder = completionOrder,
        publishedAt = publishedAt,
    )
}

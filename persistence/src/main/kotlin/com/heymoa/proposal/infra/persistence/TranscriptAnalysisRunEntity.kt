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

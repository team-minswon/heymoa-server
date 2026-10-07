package com.heymoa.proposal.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.time.temporal.ChronoUnit

/** apply 요청 한 건. id 는 heymoa-ai 가 시도마다 발급한 runId 다. 상태 컬럼은 없고 `completedAt`·`rejectionReason` 으로 읽는다. */
@Entity
@Table(name = "transcript_analysis_runs")
class TranscriptAnalysisRun private constructor(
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
) : AuditableEntity() {
    @Column(name = "rejection_reason", length = 64)
    var rejectionReason: String? = null
        protected set

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    /** 실제 종결 트랜잭션의 회의별 순서입니다. 과거 출처 부재는 null로 보존합니다. */
    @Column
    var completionOrder: Long? = null
        protected set

    /** 노트 토픽으로 나간 시각. 비어 있으면 발행 대기다. 거절된 run 은 낼 것이 없어 비어 있어도 대기가 아니다. */
    @Column(name = "published_at")
    var publishedAt: Instant? = null
        protected set

    val completed: Boolean
        get() = completedAt != null

    fun status(changeCount: Int): TranscriptAnalysisRunStatus = when {
        completedAt == null -> TranscriptAnalysisRunStatus.IN_PROGRESS
        rejectionReason != null -> TranscriptAnalysisRunStatus.REJECTED_INVALID
        changeCount == 0 && dropReasons.isNotEmpty() -> TranscriptAnalysisRunStatus.REJECTED_OUTPUT
        dropReasons.isNotEmpty() -> TranscriptAnalysisRunStatus.PARTIAL_RECORDED
        else -> TranscriptAnalysisRunStatus.APPLIED
    }

    fun complete(at: Instant, order: Long? = null) {
        check(completedAt == null) { "이미 끝난 run 입니다." }
        require(order == null || order > 0) { "종결 순서는 양수여야 합니다." }
        completionOrder = order
        completedAt = at.truncatedTo(ChronoUnit.MILLIS)
    }

    fun reject(reason: String, at: Instant, order: Long? = null) {
        check(completedAt == null) { "이미 끝난 run 입니다." }
        require(order == null || order > 0) { "종결 순서는 양수여야 합니다." }
        completionOrder = order
        rejectionReason = reason
        completedAt = at.truncatedTo(ChronoUnit.MILLIS)
    }

    fun publish(at: Instant) {
        check(completedAt != null && rejectionReason == null) { "발행할 수 없는 run 입니다." }
        check(publishedAt == null) { "이미 발행한 run 입니다." }
        publishedAt = at
    }

    companion object {
        fun start(
            id: String,
            noteId: String,
            startSequence: Long,
            endSequence: Long,
            dropReasons: List<String>,
        ): TranscriptAnalysisRun = TranscriptAnalysisRun(id, noteId, startSequence, endSequence, dropReasons)
    }
}

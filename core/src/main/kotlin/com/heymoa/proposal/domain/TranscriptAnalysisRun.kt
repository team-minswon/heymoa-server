package com.heymoa.proposal.domain

import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import java.time.Instant
import java.time.temporal.ChronoUnit

class TranscriptAnalysisRun private constructor(
    val id: String,
    val noteId: String,
    val startSequence: Long,
    val endSequence: Long,
    val dropReasons: List<String>,
    rejectionReason: String?,
    completedAt: Instant?,
    completionOrder: Long?,
    publishedAt: Instant?,
) {
    var rejectionReason: String? = rejectionReason
        private set

    var completedAt: Instant? = completedAt
        private set

    var completionOrder: Long? = completionOrder
        private set

    var publishedAt: Instant? = publishedAt
        private set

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
        ): TranscriptAnalysisRun =
            TranscriptAnalysisRun(id, noteId, startSequence, endSequence, dropReasons, null, null, null, null)

        fun restore(
            id: String,
            noteId: String,
            startSequence: Long,
            endSequence: Long,
            dropReasons: List<String>,
            rejectionReason: String?,
            completedAt: Instant?,
            completionOrder: Long?,
            publishedAt: Instant?,
        ): TranscriptAnalysisRun = TranscriptAnalysisRun(
            id,
            noteId,
            startSequence,
            endSequence,
            dropReasons,
            rejectionReason,
            completedAt,
            completionOrder,
            publishedAt,
        )
    }
}

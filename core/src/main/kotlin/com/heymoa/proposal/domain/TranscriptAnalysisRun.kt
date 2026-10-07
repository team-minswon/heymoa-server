package com.heymoa.proposal.domain

import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * apply 요청 한 건. id 는 heymoa-ai 가 시도마다 발급한 runId 다. 상태 컬럼은 없고 `completedAt`·`rejectionReason` 으로 읽는다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-985). 변경 감지로 저장되지 않으니 [complete]·[reject]·[publish] 한 서비스가 `save` 를 명시한다.
 */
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

    /** 실제 종결 트랜잭션의 회의별 순서입니다. 과거 출처 부재는 null로 보존합니다. */
    var completionOrder: Long? = completionOrder
        private set

    /** 노트 토픽으로 나간 시각. 비어 있으면 발행 대기다. 거절된 run 은 낼 것이 없어 비어 있어도 대기가 아니다. */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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

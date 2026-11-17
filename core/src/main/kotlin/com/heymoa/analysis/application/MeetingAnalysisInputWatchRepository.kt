package com.heymoa.analysis.application

import java.time.Instant

interface MeetingAnalysisInputWatchRepository {
    fun findUnrequestedEnded(
        endedAfter: Instant,
        endedBefore: Instant,
        after: UnrequestedMeeting?,
        limit: Int,
    ): List<UnrequestedMeeting>

    /** 처음 적었으면 true, 이미 적혀 있거나 노트가 지워졌으면 false 입니다. */
    fun markOverdueReported(noteId: String, now: Instant): Boolean

    data class UnrequestedMeeting(val noteId: String, val endedAt: Instant)
}

package com.heymoa.analysis.application

import java.time.Instant

/** 종료했는데 분석 요청이 없는 회의를 찾고, 입력 준비 시한 초과를 노트마다 한 번만 적는다([RecoverUnrequestedMeetingAnalysisHandler]). */
interface MeetingAnalysisInputWatchRepository {
    /** ([endedAfter], [endedBefore]) 사이에 종료했고 분석 요청 행이 하나도 없는 회의. 종료 순이고 [limit] 건까지. */
    fun findUnrequestedEnded(endedAfter: Instant, endedBefore: Instant, limit: Int): List<UnrequestedMeeting>

    /** 처음 적었으면 true. 이미 적혀 있거나 노트가 지워졌으면 false 다. 부르는 쪽 트랜잭션 안에서 노트를 잠근 뒤 부른다. */
    fun markOverdueReported(noteId: String, now: Instant): Boolean

    data class UnrequestedMeeting(val noteId: String, val endedAt: Instant)
}

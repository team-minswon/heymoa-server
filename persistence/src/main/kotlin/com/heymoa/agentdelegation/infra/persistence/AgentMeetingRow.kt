package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [AgentMeeting] 으로 나간다. */
data class AgentMeetingRow @QueryProjection constructor(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val sortedAt: Instant,
    val startedAt: Instant?,
    val createdAt: Instant,
    val endedAt: Instant?,
    val segmentCount: Long,
) {
    fun toProjection(): AgentMeeting =
        AgentMeeting(meetingId, title, status, sortedAt, startedAt, createdAt, endedAt, segmentCount)
}

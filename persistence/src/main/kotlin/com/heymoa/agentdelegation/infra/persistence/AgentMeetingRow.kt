package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Duration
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
    val recordedStartedAt: Instant? = null,
) {
    fun toProjection(): AgentMeeting = AgentMeeting(
        meetingId,
        title,
        status,
        sortedAt,
        startedAt,
        createdAt,
        if (status == MeetingStatus.ENDED && recordedStartedAt != null && startedAt != null && endedAt != null) {
            startedAt.plus(Duration.between(recordedStartedAt, endedAt))
        } else {
            endedAt
        },
        segmentCount,
    )
}

data class AgentNoteScopeRow @QueryProjection constructor(
    val noteId: String,
    val projectId: String,
    val title: String,
) {
    fun toProjection(): AgentNoteScope = AgentNoteScope(noteId, projectId, title)
}

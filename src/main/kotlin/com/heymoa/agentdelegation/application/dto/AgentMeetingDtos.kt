package com.heymoa.agentdelegation.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/**
 * 회의 목록 한 줄. [sortedAt] 은 정렬·커서용이다 — 시작 시각, 시작하지 않았으면 만든 시각(화면 목록과 같은 축).
 * 밖으로는 내보내지 않는다. 시작 전 회의에 만든 시각을 「시작 시각」으로 주면 에이전트가 시작한 회의로 읽는다.
 */
data class AgentMeeting @QueryProjection constructor(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val sortedAt: Instant,
    val startedAt: Instant?,
    val createdAt: Instant,
    val endedAt: Instant?,
)

data class AgentMeetingsPage(val meetings: List<AgentMeeting>, val hasMore: Boolean)

/** 확정 발화 한 줄. [speaker] 는 화면과 같은 규칙으로 정한 이름이고, 정할 수 없으면 `null` 이다. */
data class AgentTranscriptLine(
    val segmentId: String,
    val startedAtMs: Long,
    val sequence: Long,
    val speaker: String?,
    val text: String,
)

data class AgentTranscriptPage(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val lines: List<AgentTranscriptLine>,
    val hasMore: Boolean,
)

package com.heymoa.agentdelegation.application.dto

import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

/**
 * 회의 목록 한 줄. [sortedAt] 은 정렬·커서용이다 — 시작 시각, 시작하지 않았으면 만든 시각(화면 목록과 같은 축).
 * 밖으로는 내보내지 않는다. 시작 전 회의에 만든 시각을 「시작 시각」으로 주면 에이전트가 시작한 회의로 읽는다.
 */
data class AgentMeeting(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val sortedAt: Instant,
    val startedAt: Instant?,
    val createdAt: Instant,
    val endedAt: Instant?,
    /** 저장된 발화 수. 저장된 발화는 모두 확정본이다. */
    val segmentCount: Long,
)

/** 검색 범위의 노트 하나와 그 프로젝트. [title] 은 결과가 가리킨 회의의 제목 표에 쓴다. */
data class AgentNoteScope(val noteId: String, val projectId: String, val title: String)

/** [recordedDurationMs] 는 회의 ID → 화면 노트 목록과 같은 녹음 길이(ms). 녹음하지 않은 회의는 0 이다. */
data class AgentMeetingsPage(
    val meetings: List<AgentMeeting>,
    val recordedDurationMs: Map<String, Long>,
    val hasMore: Boolean,
)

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

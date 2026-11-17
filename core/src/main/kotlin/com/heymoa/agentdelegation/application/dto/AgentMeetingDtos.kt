package com.heymoa.agentdelegation.application.dto

import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class AgentMeeting(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val sortedAt: Instant,
    val startedAt: Instant?,
    val createdAt: Instant,
    val endedAt: Instant?,
    val segmentCount: Long,
)

data class AgentNoteScope(val noteId: String, val projectId: String, val title: String)

data class AgentMeetingsPage(
    val meetings: List<AgentMeeting>,
    val recordedDurationMs: Map<String, Long>,
    val hasMore: Boolean,
)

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

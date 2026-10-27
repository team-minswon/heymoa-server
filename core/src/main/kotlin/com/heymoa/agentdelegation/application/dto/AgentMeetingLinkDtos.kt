package com.heymoa.agentdelegation.application.dto

import com.heymoa.project.application.dto.ProjectMeetingLinks

/** 회의 간 연결의 근거 발화. 연결을 만든 회의(출발 쪽)의 발화다. 원문은 싣지 않는다. */
data class AgentLinkEvidence(val meetingId: String, val segmentId: String, val atMs: Long)

data class AgentMeetingLink(val link: ProjectMeetingLinks.MeetingLink, val evidence: List<AgentLinkEvidence>)

/**
 * `list_meeting_links` 의 결과. [recentEndedMeetings] 는 읽은 범위 — 최근 끝난 회의 그만큼 사이의 연결만 있다. 그보다 옛 회의
 * 사이의 연결은 없는 것이 아니라 범위 밖이다.
 */
data class AgentProjectMeetingLinks(
    val projectId: String,
    val recentEndedMeetings: Int,
    val meetings: List<ProjectMeetingLinks.Note>,
    val links: List<AgentMeetingLink>,
    val conflicts: List<AgentMeetingLink>,
    val agendaLinks: List<ProjectMeetingLinks.AgendaLink>,
)

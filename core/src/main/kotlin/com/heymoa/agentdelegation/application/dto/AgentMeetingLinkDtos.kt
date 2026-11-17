package com.heymoa.agentdelegation.application.dto

import com.heymoa.project.application.dto.ProjectMeetingLinks

data class AgentLinkEvidence(val meetingId: String, val segmentId: String, val atMs: Long)

data class AgentMeetingLink(val link: ProjectMeetingLinks.MeetingLink, val evidence: List<AgentLinkEvidence>)

data class AgentProjectMeetingLinks(
    val projectId: String,
    val recentEndedMeetings: Int,
    val meetings: List<ProjectMeetingLinks.Note>,
    val links: List<AgentMeetingLink>,
    val conflicts: List<AgentMeetingLink>,
    val agendaLinks: List<ProjectMeetingLinks.AgendaLink>,
)

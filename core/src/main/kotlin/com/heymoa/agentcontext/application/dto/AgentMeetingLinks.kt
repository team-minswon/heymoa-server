package com.heymoa.agentcontext.application.dto

import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectMeetingLinks
import java.time.Instant

enum class MeetingLinkReadPhase { RELATIONS, SUMMARY, LINKS }

data class AgentMeetingLinksQuery(
    val requestId: String? = null,
    val afterLinkIndex: Int = 0,
    val beforeCreatedAt: Instant? = null,
    val beforeRequestId: String? = null,
    val limit: Int? = null,
    val summaryRequestId: String? = null,
    val phase: MeetingLinkReadPhase = MeetingLinkReadPhase.RELATIONS,
)

data class AgentMeetingLinks(
    val sourceNoteId: String,
    val requestId: String?,
    val notes: List<EndedMeetingHeader>,
    val meetingLinks: List<MeetingLink>,
    val agendaLinks: List<AgendaLink>,
    val nextLinkIndex: Int?,
    val nextBeforeCreatedAt: Instant?,
    val nextBeforeRequestId: String?,
    val inspectedLinks: Int,
    val callbackQueries: Int,
    val hasMore: Boolean,
    val stopReason: KnowledgeTraversalStop,
    val summaryRequestId: String? = null,
    val phase: MeetingLinkReadPhase = MeetingLinkReadPhase.LINKS,
    val conflicts: List<MeetingLink> = emptyList(),
) {
    data class MeetingLink(val index: Int, val link: ProjectMeetingLinks.MeetingLink)
    data class AgendaLink(val index: Int, val link: ProjectMeetingLinks.AgendaLink)
}

data class AgentMeetingPage(
    val meetings: List<EndedMeetingHeader>,
    val nextStartedAt: Instant?,
    val nextNoteId: String?,
    val hasMore: Boolean,
)

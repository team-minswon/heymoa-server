package com.heymoa.agentcontext.application.dto

import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectMeetingLinks
import java.time.Instant

data class AgentMeetingLinksQuery(
    val requestId: String? = null,
    val afterLinkIndex: Int = 0,
    val beforeCreatedAt: Instant? = null,
    val beforeRequestId: String? = null,
    val limit: Int? = null,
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

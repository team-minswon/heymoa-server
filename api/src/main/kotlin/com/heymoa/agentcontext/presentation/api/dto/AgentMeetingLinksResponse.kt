package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentMeetingLinks
import com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.project.presentation.api.dto.ProjectMeetingLinksResponse
import java.time.Instant

data class AgentMeetingLinksResponse(
    val sourceNoteId: String,
    val requestId: String?,
    val notes: List<AgentMeetingPageResponse.Meeting>,
    val meetingLinks: List<MeetingLink>,
    val agendaLinks: List<AgendaLink>,
    val nextLinkIndex: Int?,
    val nextBeforeCreatedAt: Instant?,
    val nextBeforeRequestId: String?,
    val inspectedLinks: Int,
    val callbackQueries: Int,
    val hasMore: Boolean,
    val stopReason: KnowledgeTraversalStop,
    val summaryRequestId: String?,
    val phase: MeetingLinkReadPhase,
    val conflicts: List<MeetingLink>,
) {
    data class MeetingLink(val index: Int, val link: ProjectMeetingLinksResponse.MeetingLinkResponse)
    data class AgendaLink(val index: Int, val link: ProjectMeetingLinksResponse.AgendaLinkResponse)

    companion object {
        fun from(result: AgentMeetingLinks): AgentMeetingLinksResponse {
            val links = ProjectMeetingLinksResponse.from(
                ProjectMeetingLinks(
                    emptyList(),
                    result.meetingLinks.map {
                        it.link
                    },
                    result.agendaLinks.map { it.link },
                    result.conflicts.map { it.link },
                ),
            )
            return AgentMeetingLinksResponse(
                result.sourceNoteId, result.requestId, result.notes.map(AgentMeetingPageResponse.Meeting::from),
                result.meetingLinks.zip(links.meetingLinks) { indexed, link -> MeetingLink(indexed.index, link) },
                result.agendaLinks.zip(links.agendaLinks) { indexed, link -> AgendaLink(indexed.index, link) },
                result.nextLinkIndex, result.nextBeforeCreatedAt, result.nextBeforeRequestId,
                result.inspectedLinks, result.callbackQueries, result.hasMore, result.stopReason,
                result.summaryRequestId, result.phase,
                result.conflicts.zip(links.conflicts) { indexed, link -> MeetingLink(indexed.index, link) },
            )
        }
    }
}

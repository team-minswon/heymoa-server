package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentMeetingPage
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import java.time.Instant

data class AgentMeetingPageResponse(
    val meetings: List<Meeting>,
    val nextStartedAt: Instant?,
    val nextNoteId: String?,
    val hasMore: Boolean,
) {
    data class Meeting(val noteId: String, val title: String, val startedAt: Instant) {
        companion object {
            fun from(header: EndedMeetingHeader) = Meeting(header.noteId, header.title, header.startedAt)
        }
    }
    companion object {
        fun from(page: AgentMeetingPage) = AgentMeetingPageResponse(
            page.meetings.map(Meeting::from),
            page.nextStartedAt,
            page.nextNoteId,
            page.hasMore,
        )
    }
}

package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentMeetingLinksQuery
import com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase
import org.springframework.format.annotation.DateTimeFormat
import java.time.Instant

data class AgentMeetingLinksRequest(
    val requestId: String? = null,
    val afterLinkIndex: Int = 0,
    @param:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    val beforeCreatedAt: Instant? = null,
    val beforeRequestId: String? = null,
    val limit: Int? = null,
    val summaryRequestId: String? = null,
    val phase: MeetingLinkReadPhase = MeetingLinkReadPhase.RELATIONS,
) {
    fun toQuery() = AgentMeetingLinksQuery(
        requestId,
        afterLinkIndex,
        beforeCreatedAt,
        beforeRequestId,
        limit,
        summaryRequestId,
        phase,
    )
}

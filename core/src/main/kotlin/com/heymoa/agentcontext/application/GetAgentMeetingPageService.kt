package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentMeetingPage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetAgentMeetingPageService(
    private val meetings: EndedMeetingQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        projectId: String,
        noteIds: Set<String>?,
        afterStartedAt: Instant?,
        afterNoteId: String?,
        limit: Int?,
    ): AgentMeetingPage {
        val size = limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit || (afterStartedAt == null) != (afterNoteId == null)) {
            throw AgentQueryInvalidException()
        }
        val rows = meetings.headers(projectId, noteIds, afterStartedAt, afterNoteId, size + 1)
        val selected = rows.take(size)
        val more = rows.size > size
        val last = selected.lastOrNull()?.takeIf { more }
        return AgentMeetingPage(selected, last?.startedAt, last?.noteId, more)
    }
}

package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingsPage
import com.heymoa.note.application.NoteQueryDao
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetAgentMeetingsService(
    private val scope: AgentMeetingScopeHandler,
    private val dao: AgentMeetingQueryDao,
    private val notes: NoteQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        limit: Int,
        afterSortedAt: Instant?,
        afterId: String?,
    ): AgentMeetingsPage {
        scope.requireProject(userId, workspaceId, projectId)
        val page = dao.findMeetings(projectId, limit + 1L, afterSortedAt, afterId)
        val meetings = page.take(limit)
        val timings = notes.findTimingSnapshotsByNoteIds(meetings.map { it.meetingId })
        val recorded = meetings.associate { it.meetingId to (timings[it.meetingId]?.recordedDurationMs ?: 0L) }
        return AgentMeetingsPage(meetings, recorded, page.size > limit)
    }
}

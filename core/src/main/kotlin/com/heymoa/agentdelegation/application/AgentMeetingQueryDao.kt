package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import java.time.Instant

interface AgentMeetingQueryDao {
    fun findMeetings(projectId: String, limit: Long, afterSortedAt: Instant?, afterId: String?): List<AgentMeeting>

    fun findNoteScope(workspaceId: String, projectId: String?): List<AgentNoteScope>
}

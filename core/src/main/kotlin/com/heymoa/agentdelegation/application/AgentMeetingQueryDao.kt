package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeeting
import java.time.Instant

interface AgentMeetingQueryDao {
    /**
     * 프로젝트의 회의를 화면 목록과 같은 순서로 — 시작 시각(없으면 만든 시각) 내림차순, 같으면 ID 내림차순.
     * 커서는 그 둘을 함께 받는다. 하나만 오면 처음부터다.
     */
    fun findMeetings(projectId: String, limit: Long, afterSortedAt: Instant?, afterId: String?): List<AgentMeeting>
}

package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import java.time.Instant

interface AgentMeetingQueryDao {
    /**
     * 프로젝트의 회의를 화면 목록과 같은 순서로 — 시작 시각(없으면 만든 시각) 내림차순, 같으면 ID 내림차순.
     * 커서는 그 둘을 함께 받는다. 하나만 오면 처음부터다.
     */
    fun findMeetings(projectId: String, limit: Long, afterSortedAt: Instant?, afterId: String?): List<AgentMeeting>

    /**
     * 검색 범위(APP-1463) — 워크스페이스의 노트와 그 프로젝트. [projectId] 를 주면 그 프로젝트의 노트만이다. 노트 수 상한은 두지
     * 않는다(노트 ID 13자라 수천 개도 수십 KB). 순서는 정하지 않는다.
     */
    fun findNoteScope(workspaceId: String, projectId: String?): List<AgentNoteScope>
}

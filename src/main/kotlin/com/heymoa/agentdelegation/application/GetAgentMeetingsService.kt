package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingsPage
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 외부 에이전트가 고를 회의 목록. 항목이 하나도 뽑히지 않은 회의, 시작하지 않은 회의도 나온다 — 전사에 닿으려면 회의를 고를
 * 길이 항목 출처 말고도 있어야 한다(APP-843). 위임한 워크스페이스 밖의 프로젝트는 없는 프로젝트와 같다.
 */
@Service
class GetAgentMeetingsService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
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
        access.requireMember(workspaceId, userId)
        projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        // 한 건 더 읽어 「더 있나」를 정한다(선례: 알림 목록)
        val page = dao.findMeetings(projectId, limit + 1L, afterSortedAt, afterId)
        val meetings = page.take(limit)
        // 녹음 길이는 화면 목록과 같은 계산을 자른 쪽에만 돌린다 — 정렬 축이 아니라 SQL 로 내릴 까닭이 없다(APP-850)
        val timings = notes.findTimingSnapshotsByNoteIds(meetings.map { it.meetingId })
        val recorded = meetings.associate { it.meetingId to (timings[it.meetingId]?.recordedDurationMs ?: 0L) }
        return AgentMeetingsPage(meetings, recorded, page.size > limit)
    }
}

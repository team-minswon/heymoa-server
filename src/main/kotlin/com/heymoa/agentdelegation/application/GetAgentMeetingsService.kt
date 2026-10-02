package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingsPage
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
        return AgentMeetingsPage(page.take(limit), page.size > limit)
    }
}

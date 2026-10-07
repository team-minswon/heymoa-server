package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskFilter
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * 에이전트가 조건으로 거른 할 일을 한 번에 읽는다. 담당은 `none`(없음)·`me`(요청자)·계정 ID 이고,
 * `overdue` 는 「미완료이고 기한이 오늘(`Asia/Seoul`)보다 앞」이다.
 */
@Service
class GetAgentTasksService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, query: Query): List<ProjectTaskResult> {
        access.requireMember(workspaceId, userId)
        // 다른 워크스페이스의 프로젝트를 주면 빈 목록이 아니라 404 로 알린다
        query.projectId?.let { projects.findByIdAndWorkspaceId(it, workspaceId) ?: throw ProjectNotFoundException() }
        val today = LocalDate.now(clock.withZone(SEOUL))
        val filter = ProjectTaskFilter(
            projectId = query.projectId,
            status = if (query.overdue) KnowledgeTaskStatus.OPEN else query.status,
            unassigned = query.assignee == NONE,
            assigneeUserId = query.assignee?.takeIf { it != NONE }?.let { if (it == ME) userId else it },
            dueBefore = if (query.overdue) minOf(today, query.dueBefore ?: today) else query.dueBefore,
            dueMissing = query.dueMissing,
        )
        return tasks.filteredTasks(workspaceId, filter)
    }

    data class Query(
        val projectId: String?,
        val status: KnowledgeTaskStatus?,
        val assignee: String?,
        val dueBefore: LocalDate?,
        val dueMissing: Boolean,
        val overdue: Boolean,
    )

    private companion object {
        const val NONE = "none"
        const val ME = "me"
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

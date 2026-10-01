package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 미완료 할 일을 페이지로 읽는다. 화면의 할 일 목록과 같은 표·같은 모양이고, 상태와 페이지를 DB 에서 자른다는 것만 다르다 —
 * 외부 에이전트는 이어 읽기마다 다시 부르므로 전체를 읽고 거르면 그 비용이 페이지마다 반복된다.
 */
@Service
class GetOpenTasksService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val tasks: ProjectTaskQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String?,
        afterTaskId: String?,
        limit: Int,
    ): ProjectKnowledgePage<ProjectTaskResult> {
        access.requireMember(workspaceId, userId)
        if (projectId !=
            null
        ) {
            projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        }
        // 커서가 이 범위의 할 일이 아니면 거절한다. ID 대소만 보면 남의 커서가 앞쪽 할 일을 조용히 건너뛴다
        if (afterTaskId != null && !tasks.taskInScope(workspaceId, projectId, afterTaskId)) {
            throw ProjectKnowledgePageInvalidException()
        }
        // 한 개 더 읽어 다음 페이지가 있는지 본다
        return tasks.openTasks(workspaceId, projectId, afterTaskId, limit + 1).toKnowledgePage(limit) { it.taskId }
    }
}

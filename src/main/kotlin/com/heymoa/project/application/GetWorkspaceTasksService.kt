package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 워크스페이스의 할 일 전부.
 *
 * 프로젝트 단위 경로는 남는다 — 프로젝트 하나만 보는 화면이 따로 있고, 경로 템플릿을 POST 와
 * 공유해 GET 만 지워도 경로 수가 안 준다.
 */
@Service
class GetWorkspaceTasksService(private val access: WorkspaceAccessHandler, private val tasks: ProjectTaskQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<ProjectTaskResult> {
        access.requireMember(workspaceId, userId)
        return tasks.workspaceTasks(workspaceId)
    }
}

package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult

interface ProjectTaskQueryDao {
    /** 프로젝트의 할 일 전체를 ID 오름차순으로. 완료·취소한 할 일도 상태와 함께 싣습니다. */
    fun tasks(projectId: String): List<ProjectTaskResult>

    /** 워크스페이스의 할 일 전체를 ID 오름차순으로. 프로젝트마다 나눠 받던 것을 한 번에 받습니다. */
    fun workspaceTasks(workspaceId: String): List<ProjectTaskResult>

    /** 그 할 일의 판 이력을 판 오름차순으로. 다른 프로젝트의 할 일이면 비어 있습니다. */
    fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult>
}

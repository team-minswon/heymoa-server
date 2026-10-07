package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskFilter
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult

interface ProjectTaskQueryDao {
    /** 프로젝트의 할 일 전체를 ID 오름차순으로. 완료·취소한 할 일도 상태와 함께 싣습니다. */
    fun tasks(projectId: String): List<ProjectTaskResult>

    /** 워크스페이스의 할 일 전체를 ID 오름차순으로. 프로젝트마다 나눠 받던 것을 한 번에 받습니다. */
    fun workspaceTasks(workspaceId: String): List<ProjectTaskResult>

    /** 워크스페이스의 할 일 중 [filter] 를 모두 만족하는 것을 ID 오름차순으로. */
    fun filteredTasks(workspaceId: String, filter: ProjectTaskFilter): List<ProjectTaskResult>

    /**
     * 워크스페이스의 미완료 할 일 한 페이지를 ID 오름차순으로. [projectId] 가 있으면 그 프로젝트만이고, `after` 다음부터
     * `limit` 개를 DB 에서 자릅니다.
     */
    fun openTasks(workspaceId: String, projectId: String?, after: String?, limit: Int): List<ProjectTaskResult>

    /**
     * 그 할 일이 이 범위(워크스페이스, 주면 그 프로젝트)에 있나. 이어 읽기 커서를 확인합니다. **상태는 보지 않습니다** — 앞
     * 페이지를 읽은 뒤 끝난 할 일도 커서가 될 수 있습니다.
     */
    fun taskInScope(workspaceId: String, projectId: String?, taskId: String): Boolean

    /** 그 할 일의 판 이력을 판 오름차순으로. 다른 프로젝트의 할 일이면 비어 있습니다. */
    fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult>
}

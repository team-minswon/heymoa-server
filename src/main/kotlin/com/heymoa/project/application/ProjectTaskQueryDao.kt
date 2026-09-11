package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult

interface ProjectTaskQueryDao {
    /** 프로젝트의 할 일 전체. 회의가 끝낸 할 일도 `current = false` 로 함께 싣고, ID 오름차순입니다. */
    fun tasks(projectId: String): List<ProjectTaskResult>

    /** 그 할 일의 판 이력을 판 오름차순으로. 다른 프로젝트의 할 일이면 비어 있습니다. */
    fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult>
}

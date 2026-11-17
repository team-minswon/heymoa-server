package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.shared.domain.KnowledgeReference

interface ProjectTaskQueryDao {
    fun tasks(projectId: String): List<ProjectTaskResult>

    /** 정렬 키에 글 내용을 넣지 않습니다. DB 콜레이션과 브라우저의 한국어 정렬이 같지 않아 쪽 경계가 어긋납니다. */
    fun workspaceTaskPage(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        limit: Int?,
        after: WorkspaceTaskCursor?,
    ): WorkspaceTaskPage

    fun taskCandidates(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        candidateIds: List<String>,
        limit: Int,
        references: List<KnowledgeReference>? = null,
    ): List<ProjectTaskResult>

    fun openTasks(workspaceId: String, projectId: String?, after: String?, limit: Int): List<ProjectTaskResult>

    fun taskInScope(workspaceId: String, projectId: String?, taskId: String): Boolean

    fun revision(projectId: String, taskId: String, revision: Long): ProjectTaskRevisionResult?

    fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult>
}

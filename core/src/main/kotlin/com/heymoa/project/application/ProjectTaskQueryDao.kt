package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.shared.domain.KnowledgeReference

interface ProjectTaskQueryDao {
    /** 프로젝트의 할 일 전체를 ID 오름차순으로. 완료·취소한 할 일도 상태와 함께 싣습니다. */
    fun tasks(projectId: String): List<ProjectTaskResult>

    /**
     * 워크스페이스의 할 일 한 쪽을 `(기한 오름차순·기한 없음 뒤, ID 오름차순)` 으로. [limit] 이 없으면 [after] 뒤의 전건이다.
     * 정렬 키에 글 내용을 넣지 않는다 — DB 콜레이션과 브라우저의 한국어 정렬이 같지 않아 쪽 경계가 어긋난다.
     */
    fun workspaceTaskPage(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        limit: Int?,
        after: WorkspaceTaskCursor?,
    ): WorkspaceTaskPage

    /** 원본 조건을 통과한 후보를 전달받은 순서대로 최대 [limit]개 읽습니다. */
    fun taskCandidates(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        candidateIds: List<String>,
        limit: Int,
        references: List<KnowledgeReference>? = null,
    ): List<ProjectTaskResult>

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

    fun revision(projectId: String, taskId: String, revision: Long): ProjectTaskRevisionResult?

    /** 그 할 일의 판 이력을 판 오름차순으로. 다른 프로젝트의 할 일이면 비어 있습니다. */
    fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult>
}

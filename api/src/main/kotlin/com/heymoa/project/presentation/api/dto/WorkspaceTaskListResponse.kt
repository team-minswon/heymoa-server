package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.TaskStatusCounts
import com.heymoa.project.application.dto.WorkspaceTaskPage
import java.time.LocalDate

/**
 * 정렬은 `(기한 오름차순·기한 없음 뒤, taskId 오름차순)` 입니다. [totalCount] 는 쪽·커서와 무관한 현재 거르기(`status` 포함)의 전체 수,
 * [counts] 는 `status` 만 뺀 거르기의 상태별 전체 수입니다. [hasMore] 가 true 일 때만 [nextTaskId] 에 값이 있고, 다음 요청이
 * `afterDue`·`afterTaskId` 로 그대로 싣습니다. 요청에 `limit` 이 없으면 [hasMore] 는 늘 false 입니다.
 */
data class WorkspaceTaskListResponse(
    val tasks: List<ProjectTaskResponse>,
    val totalCount: Long,
    val counts: TaskStatusCountsResponse,
    val hasMore: Boolean,
    val nextDue: LocalDate?,
    val nextTaskId: String?,
) {
    companion object {
        fun from(page: WorkspaceTaskPage) = WorkspaceTaskListResponse(
            page.tasks.map(ProjectTaskResponse::from),
            page.totalCount,
            TaskStatusCountsResponse.from(page.counts),
            page.hasMore,
            page.nextCursor?.due,
            page.nextCursor?.taskId,
        )
    }
}

data class TaskStatusCountsResponse(val open: Long, val completed: Long, val cancelled: Long) {
    companion object {
        fun from(counts: TaskStatusCounts) = TaskStatusCountsResponse(counts.open, counts.completed, counts.cancelled)
    }
}

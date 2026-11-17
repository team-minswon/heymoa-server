package com.heymoa.project.application.dto

import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

data class WorkspaceTaskFilter(
    val status: KnowledgeTaskStatus? = null,
    val assigneeUserId: String? = null,
    val projectId: String? = null,
    val unassigned: Boolean = false,
    val dueBefore: LocalDate? = null,
    val dueMissing: Boolean = false,
    val projectIds: Set<String>? = null,
)

data class WorkspaceTaskCursor(val due: LocalDate?, val taskId: String)

data class TaskStatusCounts(val open: Long, val completed: Long, val cancelled: Long) {
    fun of(status: KnowledgeTaskStatus): Long = when (status) {
        KnowledgeTaskStatus.OPEN -> open
        KnowledgeTaskStatus.COMPLETED -> completed
        KnowledgeTaskStatus.CANCELLED -> cancelled
    }
}

data class WorkspaceTaskPage(
    val tasks: List<ProjectTaskResult>,
    val totalCount: Long,
    val counts: TaskStatusCounts,
    val hasMore: Boolean,
    val nextCursor: WorkspaceTaskCursor?,
)

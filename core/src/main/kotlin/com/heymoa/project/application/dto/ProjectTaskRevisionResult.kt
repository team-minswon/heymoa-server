package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskRevisionResult(
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    val approvalId: String?,
    val changedBy: String?,
    val changeSource: ProjectTaskChangeSource?,
    val changedAt: Instant,
    val connection: TaskChangeConnection? = null,
) {
    companion object {
        fun from(
            revision: ProjectTaskRevision,
            assignees: Map<Assignee, ResolvedAssignee>,
            connection: TaskChangeConnection? = null,
        ) = ProjectTaskRevisionResult(
            revision.revision,
            revision.content,
            revision.taskStatus,
            revision.assignee?.let(assignees::get),
            revision.due,
            revision.approvalId,
            revision.changedBy,
            revision.changeSource.takeIf { revision.approvalId == null },
            revision.createdAt,
            connection,
        )
    }
}

data class TaskChangeConnection(val delegationId: String, val name: String)

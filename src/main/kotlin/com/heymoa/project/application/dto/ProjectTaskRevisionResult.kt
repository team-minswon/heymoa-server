package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTaskRevision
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
    val changedAt: Instant,
) {
    companion object {
        fun from(revision: ProjectTaskRevision, assignees: Map<Assignee, ResolvedAssignee>) = ProjectTaskRevisionResult(
            revision.revision,
            revision.content,
            revision.taskStatus,
            revision.assignee?.let(assignees::get),
            revision.due,
            revision.approvalId,
            revision.changedBy,
            revision.createdAt,
        )
    }
}

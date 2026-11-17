package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

class ProjectTaskRevision private constructor(
    val id: String?,
    val taskId: String,
    val revision: Long,
    val approvalId: String?,
    val changedBy: String?,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: Assignee?,
    val due: LocalDate?,
    val approvalVersion: Long?,
    val storedChangeSource: ProjectTaskChangeSource?,
    val delegationId: String?,
    val createdAt: Instant,
) {
    val changeSource: ProjectTaskChangeSource
        get() = storedChangeSource ?: ProjectTaskChangeSource.MEMBER

    companion object {
        fun byApproval(task: ProjectTask, approvalId: String, approvalVersion: Long) =
            capture(task, approvalId, null, approvalVersion, null, null)

        fun byChange(
            source: ProjectTaskChangeSource,
            task: ProjectTask,
            userId: String,
            approvalVersion: Long,
            delegationId: String? = null,
        ): ProjectTaskRevision {
            require((source == ProjectTaskChangeSource.EXTERNAL_AGENT) == (delegationId != null))
            return capture(task, null, userId, approvalVersion, source, delegationId)
        }

        private fun capture(
            task: ProjectTask,
            approvalId: String?,
            changedBy: String?,
            approvalVersion: Long,
            source: ProjectTaskChangeSource?,
            delegationId: String?,
        ) = ProjectTaskRevision(
            null,
            requireNotNull(task.id),
            task.revision,
            approvalId,
            changedBy,
            task.content,
            task.taskStatus,
            task.assignee,
            task.due,
            approvalVersion,
            source,
            delegationId,
            Instant.EPOCH,
        )

        fun restore(
            id: String,
            taskId: String,
            revision: Long,
            approvalId: String?,
            changedBy: String?,
            content: String,
            taskStatus: KnowledgeTaskStatus,
            assignee: Assignee?,
            due: LocalDate?,
            approvalVersion: Long?,
            changeSource: ProjectTaskChangeSource?,
            delegationId: String?,
            createdAt: Instant,
        ) = ProjectTaskRevision(
            id,
            taskId,
            revision,
            approvalId,
            changedBy,
            content,
            taskStatus,
            assignee,
            due,
            approvalVersion,
            changeSource,
            delegationId,
            createdAt,
        )
    }
}

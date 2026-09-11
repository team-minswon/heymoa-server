package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTask
import com.querydsl.core.annotations.QueryProjection

data class ProjectTaskResult @QueryProjection constructor(
    val taskId: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assigneeText: String?,
    val dueText: String?,
    val current: Boolean,
) {
    companion object {
        fun from(task: ProjectTask) = ProjectTaskResult(
            requireNotNull(task.id),
            task.revision,
            task.content,
            task.taskStatus,
            task.assigneeText,
            task.dueText,
            task.current,
        )
    }
}

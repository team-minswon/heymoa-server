package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

class ProjectTask private constructor(val id: String?, val projectId: String, revision: Long, values: Values) {
    var revision: Long = revision
        private set

    var content: String = values.content
        private set

    var taskStatus: KnowledgeTaskStatus = values.taskStatus
        private set

    var assignee: Assignee? = values.assignee
        private set

    var due: LocalDate? = values.due
        private set

    fun values() = Values(content, taskStatus, assignee, due)

    fun revise(expectedRevision: Long, next: Values): Boolean {
        if (revision != expectedRevision) throw ProjectKnowledgeConflictException()
        if (values() == next) return false
        content = next.content
        taskStatus = next.taskStatus
        assignee = next.assignee
        due = next.due
        revision++
        return true
    }

    data class Values(
        val content: String,
        val taskStatus: KnowledgeTaskStatus,
        val assignee: Assignee?,
        val due: LocalDate?,
    ) {
        init {
            require(content.isNotEmpty()) { "할 일 내용은 비어 있을 수 없습니다." }
        }
    }

    companion object {
        fun create(
            projectId: String,
            content: String,
            taskStatus: KnowledgeTaskStatus = KnowledgeTaskStatus.OPEN,
            assignee: Assignee? = null,
            due: LocalDate? = null,
        ) = ProjectTask(null, projectId, 1, Values(content, taskStatus, assignee, due))

        fun restore(id: String, projectId: String, revision: Long, values: Values) =
            ProjectTask(id, projectId, revision, values)
    }
}

package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.QProjectTaskResult
import com.heymoa.project.application.dto.QProjectTaskRevisionResult
import com.heymoa.project.domain.QProjectTask.Companion.projectTask
import com.heymoa.project.domain.QProjectTaskRevision.Companion.projectTaskRevision
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectTaskQueryDaoImpl(private val query: JPAQueryFactory) : ProjectTaskQueryDao {
    private val task = projectTask
    private val revision = projectTaskRevision

    override fun tasks(projectId: String): List<ProjectTaskResult> = query
        .select(
            QProjectTaskResult(
                task.id,
                task.revision,
                task.content,
                task.taskStatus,
                task.assigneeText,
                task.dueText,
                task.endedAt.isNull,
            ),
        )
        .from(task)
        .where(task.projectId.eq(projectId))
        .orderBy(task.id.asc())
        .fetch()

    override fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult> = query
        .select(
            QProjectTaskRevisionResult(
                revision.revision,
                revision.content,
                revision.taskStatus,
                revision.assigneeText,
                revision.dueText,
                revision.ended,
                revision.approvalId,
                revision.changedBy,
                revision.createdAt,
            ),
        )
        .from(revision)
        .join(task).on(task.id.eq(revision.taskId))
        .where(task.projectId.eq(projectId), task.id.eq(taskId))
        .orderBy(revision.revision.asc())
        .fetch()
}

package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.domain.QProjectTask.Companion.projectTask
import com.heymoa.project.domain.QProjectTaskRevision.Companion.projectTaskRevision
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

/** 할 일은 담당을 조회 시점 모양으로 풀어 내므로 행을 읽은 뒤 [AssigneeHandler] 로 한 번에 풉니다. */
@Repository
class ProjectTaskQueryDaoImpl(private val query: JPAQueryFactory, private val assignees: AssigneeHandler) :
    ProjectTaskQueryDao {
    private val task = projectTask
    private val revision = projectTaskRevision

    override fun tasks(projectId: String): List<ProjectTaskResult> {
        val rows = query.selectFrom(task).where(task.projectId.eq(projectId)).orderBy(task.id.asc()).fetch()
        val resolved = assignees.resolve(rows.mapNotNull { it.assignee })
        return rows.map { ProjectTaskResult.from(it, resolved) }
    }

    override fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult> {
        val rows = query.selectFrom(revision)
            .join(task).on(task.id.eq(revision.taskId))
            .where(task.projectId.eq(projectId), task.id.eq(taskId))
            .orderBy(revision.revision.asc())
            .fetch()
        val resolved = assignees.resolve(rows.mapNotNull { it.assignee })
        return rows.map { ProjectTaskRevisionResult.from(it, resolved) }
    }
}

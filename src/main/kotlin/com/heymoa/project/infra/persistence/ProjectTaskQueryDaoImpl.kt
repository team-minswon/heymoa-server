package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectTaskFilter
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.QProject.Companion.project
import com.heymoa.project.domain.QProjectTask.Companion.projectTask
import com.heymoa.project.domain.QProjectTaskRevision.Companion.projectTaskRevision
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

/** 할 일은 담당을 조회 시점 모양으로 풀어 내므로 행을 읽은 뒤 [AssigneeHandler] 로 한 번에 풉니다. */
@Repository
class ProjectTaskQueryDaoImpl(private val query: JPAQueryFactory, private val assignees: AssigneeHandler) :
    ProjectTaskQueryDao {
    private val task = projectTask
    private val revision = projectTaskRevision

    override fun tasks(projectId: String): List<ProjectTaskResult> = tasksWhere(task.projectId.eq(projectId))

    /**
     * 워크스페이스의 할 일 전부. 전에는 web 이 프로젝트마다 요청을 보내고 `flatMap` 한 뒤
     * **인덱스로** 프로젝트 이름을 대조했다.
     */
    override fun workspaceTasks(workspaceId: String): List<ProjectTaskResult> =
        tasksWhere(project.workspaceId.eq(workspaceId))

    override fun filteredTasks(workspaceId: String, filter: ProjectTaskFilter): List<ProjectTaskResult> = tasksWhere(
        project.workspaceId.eq(workspaceId),
        filter.projectId?.let { task.projectId.eq(it) },
        filter.status?.let { task.taskStatus.eq(it) },
        if (filter.unassigned) task.assignee.type.isNull else null,
        filter.assigneeUserId?.let { task.assignee.type.eq(AssigneeType.USER).and(task.assignee.id.eq(it)) },
        filter.dueBefore?.let { task.due.lt(it) },
        if (filter.dueMissing) task.due.isNull else null,
    )

    override fun openTasks(
        workspaceId: String,
        projectId: String?,
        after: String?,
        limit: Int,
    ): List<ProjectTaskResult> = tasksWhere(
        project.workspaceId.eq(workspaceId),
        projectId?.let { task.projectId.eq(it) },
        task.taskStatus.eq(KnowledgeTaskStatus.OPEN),
        after?.let { task.id.gt(it) },
        limit = limit,
    )

    override fun taskInScope(workspaceId: String, projectId: String?, taskId: String): Boolean =
        query.selectOne().from(task).join(project).on(project.id.eq(task.projectId))
            .where(project.workspaceId.eq(workspaceId), projectId?.let { task.projectId.eq(it) }, task.id.eq(taskId))
            .fetchFirst() != null

    private fun tasksWhere(vararg condition: BooleanExpression?, limit: Int? = null): List<ProjectTaskResult> {
        val select = query.select(task, project.name)
            .from(task)
            .join(project).on(project.id.eq(task.projectId))
            .where(*condition)
            .orderBy(task.id.asc())
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val tasks = rows.mapNotNull { it.get(task) }
        val resolved = assignees.resolve(tasks.mapNotNull { it.assignee })
        return rows.mapNotNull { row ->
            val found = row.get(task) ?: return@mapNotNull null
            ProjectTaskResult.from(found, row.get(project.name).orEmpty(), resolved)
        }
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

package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ExternalAgentChange
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.TaskChangeConnection
import com.heymoa.project.application.dto.TaskStatusCounts
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.querydsl.core.types.OrderSpecifier
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.agentdelegation.infra.persistence.QAgentDelegationEntity.Companion.agentDelegationEntity as delegation
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.project.infra.persistence.QProjectTaskEntity.Companion.projectTaskEntity as projectTask
import com.heymoa.project.infra.persistence.QProjectTaskRevisionEntity.Companion.projectTaskRevisionEntity as projectTaskRevision

@Repository
class ProjectTaskQueryDaoImpl(private val query: JPAQueryFactory, private val assignees: AssigneeHandler) :
    ProjectTaskQueryDao {
    private val task = projectTask
    private val revision = projectTaskRevision

    private val current = QProjectTaskRevisionEntity("currentRevision")

    override fun tasks(projectId: String): List<ProjectTaskResult> = tasksWhere(task.projectId.eq(projectId))

    override fun workspaceTaskPage(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        limit: Int?,
        after: WorkspaceTaskCursor?,
    ): WorkspaceTaskPage {
        val scope = scope(workspaceId, filter)
        val rows = tasksWhere(
            *scope,
            filter.status?.let { task.taskStatus.eq(it) },
            after?.let(::afterCondition),
            limit = limit?.plus(1),
            order = arrayOf(task.due.asc().nullsLast(), task.id.asc()),
        )
        val hasMore = limit != null && rows.size > limit
        val tasks = if (hasMore) rows.take(limit!!) else rows
        val next = if (hasMore) tasks.last().let { WorkspaceTaskCursor(it.due, it.taskId) } else null
        val grouped = if (filter.status == null && after == null && !hasMore) {
            tasks.groupingBy { it.taskStatus }.eachCount().mapValues { it.value.toLong() }
        } else {
            query.select(task.taskStatus, task.id.count()).from(task).join(project).on(project.id.eq(task.projectId))
                .where(*scope).groupBy(task.taskStatus).fetch()
                .associate { requireNotNull(it.get(task.taskStatus)) to (it.get(task.id.count()) ?: 0L) }
        }
        // 목록과 개수는 두 번의 SELECT 라 그사이 바뀌면 개수가 읽은 수보다 작을 수 있습니다(READ COMMITTED). 읽은 수 밑으로 내리지 않습니다.
        val read = tasks.groupingBy { it.taskStatus }.eachCount()
        fun total(status: KnowledgeTaskStatus) = maxOf(grouped[status] ?: 0L, (read[status] ?: 0).toLong())
        val counts = TaskStatusCounts(
            total(KnowledgeTaskStatus.OPEN),
            total(KnowledgeTaskStatus.COMPLETED),
            total(KnowledgeTaskStatus.CANCELLED),
        )
        val totalCount = filter.status?.let(counts::of)
            ?: (counts.open + counts.completed + counts.cancelled)
        return WorkspaceTaskPage(tasks, totalCount, counts, hasMore, next)
    }

    private fun scope(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        candidateIds: List<String>? = null,
    ): Array<BooleanExpression?> = arrayOf(
        project.workspaceId.eq(workspaceId),
        filter.projectId?.let { task.projectId.eq(it) },
        filter.projectIds?.let { task.projectId.`in`(it) },
        filter.assigneeUserId?.let { assignedTo(workspaceId, filter.projectId, it, filter.projectIds, candidateIds) },
        if (filter.unassigned) task.assignee.type.isNull else null,
        filter.dueBefore?.let { task.due.lt(it) },
        if (filter.dueMissing) task.due.isNull else null,
    )

    override fun taskCandidates(
        workspaceId: String,
        filter: WorkspaceTaskFilter,
        candidateIds: List<String>,
        limit: Int,
        references: List<KnowledgeReference>?,
    ): List<ProjectTaskResult> {
        if (candidateIds.isEmpty()) return emptyList()
        val conditions = references?.map { task.id.eq(it.itemId).and(task.revision.eq(it.revision)) }
            ?: candidateIds.map { task.id.eq(it) }
        var rank = CaseBuilder().`when`(conditions.first()).then(0)
        conditions.drop(1).forEachIndexed { index, condition -> rank = rank.`when`(condition).then(index + 1) }
        return tasksWhere(
            *scope(workspaceId, filter, candidateIds),
            filter.status?.let { task.taskStatus.eq(it) },
            task.id.`in`(candidateIds),
            conditions.reduce(BooleanExpression::or),
            limit = limit,
            order = arrayOf(rank.otherwise(candidateIds.size).asc()),
        )
    }

    private fun afterCondition(cursor: WorkspaceTaskCursor): BooleanExpression = if (cursor.due == null) {
        task.due.isNull.and(task.id.gt(cursor.taskId))
    } else {
        task.due.gt(cursor.due).or(task.due.isNull)
            .or(task.due.eq(cursor.due).and(task.id.gt(cursor.taskId)))
    }

    private fun assignedTo(
        workspaceId: String,
        projectId: String?,
        userId: String,
        projectIds: Set<String>?,
        candidateIds: List<String>?,
    ): BooleanExpression {
        if (assignees.resolve(
                listOf(Assignee.user(userId)),
                workspaceId = null,
            ).isEmpty()
        ) {
            return Expressions.FALSE.isTrue
        }
        val stored = task.assignee.type.eq(AssigneeType.USER).and(task.assignee.id.eq(userId))
        val pairs = query.select(task.assignee.id, task.assignee.label).distinct()
            .from(task).join(project).on(project.id.eq(task.projectId))
            .where(
                project.workspaceId.eq(workspaceId),
                projectId?.let { task.projectId.eq(it) },
                projectIds?.let { task.projectId.`in`(it) },
                candidateIds?.let { task.id.`in`(it) },
                task.assignee.type.eq(AssigneeType.SPEAKER_LABEL),
            )
            .fetch()
            .map {
                Assignee.speaker(requireNotNull(it.get(task.assignee.id)), requireNotNull(it.get(task.assignee.label)))
            }
        val mine = assignees.resolve(pairs, workspaceId = null).filter { (_, resolved) ->
            resolved is ResolvedAssignee.Person && resolved.type == AssigneeType.USER && resolved.id == userId
        }.keys
        if (mine.isEmpty()) return stored
        val labelled = mine.groupBy({ it.id }, { requireNotNull(it.label) }).map { (noteId, labels) ->
            task.assignee.id.eq(noteId).and(task.assignee.label.`in`(labels))
        }.reduce { left, right -> left.or(right) }
        return stored.or(task.assignee.type.eq(AssigneeType.SPEAKER_LABEL).and(labelled))
    }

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

    private fun tasksWhere(
        vararg condition: BooleanExpression?,
        limit: Int? = null,
        order: Array<OrderSpecifier<*>> = arrayOf(task.id.asc()),
    ): List<ProjectTaskResult> {
        val select = query.select(
            task,
            project.name,
            project.workspaceId,
            current.changeSource,
            current.createdAt,
            delegation.name,
        )
            .from(task)
            .join(project).on(project.id.eq(task.projectId))
            .leftJoin(current).on(current.taskId.eq(task.id), current.revision.eq(task.revision))
            .leftJoin(delegation).on(delegation.id.eq(current.delegationId))
            .where(*condition)
            .orderBy(*order)
        val rows = (if (limit == null) select else select.limit(limit.toLong())).fetch()
        val tasks = rows.mapNotNull { it.get(task)?.toDomain() }
        val resolved = assignees.resolve(tasks.mapNotNull { it.assignee }, rows.firstOrNull()?.get(project.workspaceId))
        return rows.mapNotNull { row ->
            val found = row.get(task)?.toDomain() ?: return@mapNotNull null
            val agentChange = row.get(current.createdAt)
                ?.takeIf { row.get(current.changeSource) == ProjectTaskChangeSource.EXTERNAL_AGENT }
                ?.let { ExternalAgentChange(row.get(delegation.name), it) }
            ProjectTaskResult.from(found, row.get(project.name).orEmpty(), resolved, agentChange)
        }
    }

    override fun revision(projectId: String, taskId: String, revision: Long): ProjectTaskRevisionResult? {
        val saved = query.selectFrom(this.revision).join(task).on(task.id.eq(this.revision.taskId))
            .where(task.projectId.eq(projectId), task.id.eq(taskId), this.revision.revision.eq(revision))
            .fetchFirst()?.toDomain() ?: return null
        val workspaceId = query.select(project.workspaceId).from(project).where(project.id.eq(projectId)).fetchOne()
        return ProjectTaskRevisionResult.from(saved, assignees.resolve(listOfNotNull(saved.assignee), workspaceId))
    }

    override fun revisions(projectId: String, taskId: String): List<ProjectTaskRevisionResult> {
        val rows = query.selectFrom(revision)
            .join(task).on(task.id.eq(revision.taskId))
            .where(task.projectId.eq(projectId), task.id.eq(taskId))
            .orderBy(revision.revision.asc())
            .fetch()
        val revisions = rows.map { it.toDomain() }
        val workspaceId = query.select(project.workspaceId).from(project).where(project.id.eq(projectId)).fetchOne()
        val resolved = assignees.resolve(revisions.mapNotNull { it.assignee }, workspaceId)
        val connections = connections(
            revisions.filter {
                it.changeSource == ProjectTaskChangeSource.EXTERNAL_AGENT
            }.mapNotNull { it.delegationId },
        )
        return revisions.map { ProjectTaskRevisionResult.from(it, resolved, it.delegationId?.let(connections::get)) }
    }

    private fun connections(delegationIds: List<String>): Map<String, TaskChangeConnection> {
        if (delegationIds.isEmpty()) return emptyMap()
        return query.select(delegation.id, delegation.name).from(delegation)
            .where(delegation.id.`in`(delegationIds.distinct()))
            .fetch()
            .associate { row ->
                val id = requireNotNull(row.get(delegation.id))
                id to TaskChangeConnection(id, requireNotNull(row.get(delegation.name)))
            }
    }
}

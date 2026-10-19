package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectMeetingLinkTargetQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.project.infra.persistence.QProjectTaskEntity.Companion.projectTaskEntity as task
import com.heymoa.project.infra.persistence.QProjectTaskRevisionEntity.Companion.projectTaskRevisionEntity as revision

@Repository
class ProjectMeetingLinkTargetQueryDaoImpl(
    private val query: JPAQueryFactory,
    private val knowledge: ProjectKnowledgeQueryDao,
) : ProjectMeetingLinkTargetQueryDao {
    override fun find(projectId: String, references: Collection<KnowledgeReference>): List<ProjectKnowledgeItem> {
        if (references.isEmpty()) return emptyList()
        val wanted = references.toSet()
        val ids = wanted.map { it.itemId }
        val current = knowledge.itemsByIds(projectId, ids, withEvidence = false).filter { it.reference in wanted }
        val historical = query.selectFrom(revision).join(task).on(task.id.eq(revision.taskId))
            .where(
                task.projectId.eq(projectId),
                revision.taskId.`in`(ids),
                revision.revision.`in`(wanted.map { it.revision }),
            )
            .fetch().mapNotNull { row ->
                val reference = KnowledgeReference(row.taskId, row.revision)
                if (reference !in wanted) return@mapNotNull null
                ProjectKnowledgeItem(
                    reference,
                    ProposalKind.ACTION_ITEM,
                    row.content,
                    false,
                    row.taskStatus,
                    null,
                    row.due,
                    emptyList(),
                )
            }
        return (current + historical).distinctBy { it.reference }
    }
}

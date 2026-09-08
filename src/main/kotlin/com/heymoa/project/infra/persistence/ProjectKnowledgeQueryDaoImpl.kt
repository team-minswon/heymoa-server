package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.QApprovedKnowledgeEvidence.Companion.approvedKnowledgeEvidence
import com.heymoa.project.domain.QApprovedKnowledgeItem.Companion.approvedKnowledgeItem
import com.heymoa.project.domain.QApprovedKnowledgeRelation.Companion.approvedKnowledgeRelation
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectKnowledgeQueryDaoImpl(private val query: JPAQueryFactory) : ProjectKnowledgeQueryDao {
    override fun items(projectId: String): List<ProjectKnowledgeSnapshot.Item> = query.selectFrom(approvedKnowledgeItem)
        .where(approvedKnowledgeItem.projectId.eq(projectId)).orderBy(approvedKnowledgeItem.id.asc()).fetch().map {
            ProjectKnowledgeSnapshot.Item(
                KnowledgeReference(requireNotNull(it.id), it.revision),
                it.kind,
                it.content,
                it.current,
                it.taskStatus,
                it.assigneeText,
                it.dueText,
                it.evidenceIds.toList(),
            )
        }

    override fun relations(projectId: String): List<ProjectKnowledgeSnapshot.Relation> =
        query.selectFrom(approvedKnowledgeRelation)
            .where(
                approvedKnowledgeRelation.projectId.eq(projectId),
            ).orderBy(approvedKnowledgeRelation.id.asc()).fetch().map {
                ProjectKnowledgeSnapshot.Relation(
                    requireNotNull(it.id), it.source, it.target, it.kind, it.label, it.definitionVersion, it.reason,
                    it.conditions, it.current, it.evidenceIds.toList(),
                )
            }

    override fun evidence(projectId: String): List<ProjectKnowledgeSnapshot.Evidence> =
        query.selectFrom(approvedKnowledgeEvidence)
            .where(
                approvedKnowledgeEvidence.projectId.eq(projectId),
            ).orderBy(approvedKnowledgeEvidence.id.asc()).fetch().map {
                ProjectKnowledgeSnapshot.Evidence(
                    requireNotNull(it.id),
                    it.noteId,
                    it.segmentId,
                    it.text,
                    it.originalProposalRef,
                )
            }
}

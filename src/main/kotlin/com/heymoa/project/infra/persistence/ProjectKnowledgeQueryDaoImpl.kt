package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.QProjectKnowledgeEvidence
import com.heymoa.project.application.dto.QProjectKnowledgeItem
import com.heymoa.project.application.dto.QProjectKnowledgeRelation
import com.heymoa.project.domain.QApprovedKnowledgeEvidence.Companion.approvedKnowledgeEvidence
import com.heymoa.project.domain.QApprovedKnowledgeItem.Companion.approvedKnowledgeItem
import com.heymoa.project.domain.QApprovedKnowledgeRelation.Companion.approvedKnowledgeRelation
import com.heymoa.proposal.domain.ProposalKey
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectKnowledgeQueryDaoImpl(private val query: JPAQueryFactory) : ProjectKnowledgeQueryDao {
    override fun items(projectId: String): List<ProjectKnowledgeItem> = query.select(
        QProjectKnowledgeItem(
            approvedKnowledgeItem.id,
            approvedKnowledgeItem.revision,
            approvedKnowledgeItem.kind,
            approvedKnowledgeItem.content,
            approvedKnowledgeItem.current,
            approvedKnowledgeItem.taskStatus,
            approvedKnowledgeItem.assigneeText,
            approvedKnowledgeItem.dueText,
            approvedKnowledgeItem.evidenceIds,
        ),
    ).from(approvedKnowledgeItem)
        .where(approvedKnowledgeItem.projectId.eq(projectId)).orderBy(approvedKnowledgeItem.id.asc()).fetch()

    override fun relations(projectId: String): List<ProjectKnowledgeRelation> = query.select(
        QProjectKnowledgeRelation(
            approvedKnowledgeRelation.id,
            approvedKnowledgeRelation.source,
            approvedKnowledgeRelation.target,
            approvedKnowledgeRelation.kind,
            approvedKnowledgeRelation.label,
            approvedKnowledgeRelation.definitionVersion,
            approvedKnowledgeRelation.reason,
            approvedKnowledgeRelation.conditions,
            approvedKnowledgeRelation.current,
            approvedKnowledgeRelation.evidenceIds,
        ),
    ).from(approvedKnowledgeRelation)
        .where(approvedKnowledgeRelation.projectId.eq(projectId)).orderBy(approvedKnowledgeRelation.id.asc()).fetch()

    override fun evidence(projectId: String): List<ProjectKnowledgeEvidence> = query.select(
        QProjectKnowledgeEvidence(
            approvedKnowledgeEvidence.id,
            approvedKnowledgeEvidence.noteId,
            approvedKnowledgeEvidence.segmentId,
            approvedKnowledgeEvidence.text,
            Expressions.path(ProposalKey::class.java, approvedKnowledgeEvidence.originalProposalRef.metadata),
        ),
    ).from(approvedKnowledgeEvidence)
        .where(approvedKnowledgeEvidence.projectId.eq(projectId)).orderBy(approvedKnowledgeEvidence.id.asc()).fetch()
}

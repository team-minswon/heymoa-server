package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.QApprovedKnowledgeEvidence.Companion.approvedKnowledgeEvidence
import com.heymoa.project.domain.QApprovedKnowledgeItem.Companion.approvedKnowledgeItem
import com.heymoa.project.domain.QApprovedKnowledgeRelation.Companion.approvedKnowledgeRelation
import com.heymoa.proposal.domain.ProposalKey
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectKnowledgeQueryDaoImpl(private val query: JPAQueryFactory) : ProjectKnowledgeQueryDao {
    override fun items(projectId: String): List<ProjectKnowledgeItem> {
        val i = approvedKnowledgeItem
        val evidence = Expressions.stringPath("evidence")
        val evidenceIds = query.select(i.id, evidence).from(i).join(i.evidence, evidence)
            .where(i.projectId.eq(projectId)).fetch()
            .groupBy({ requireNotNull(it.get(i.id)) }, { requireNotNull(it.get(evidence)) })
        return query.select(i.id, i.revision, i.kind, i.content, i.current, i.taskStatus, i.assigneeText, i.dueText)
            .from(i).where(i.projectId.eq(projectId)).orderBy(i.id.asc()).fetch()
            .map { row ->
                val id = requireNotNull(row.get(i.id))
                ProjectKnowledgeItem(
                    KnowledgeReference(id, requireNotNull(row.get(i.revision))),
                    requireNotNull(row.get(i.kind)),
                    requireNotNull(row.get(i.content)),
                    requireNotNull(row.get(i.current)),
                    row.get(i.taskStatus),
                    row.get(i.assigneeText),
                    row.get(i.dueText),
                    evidenceIds[id].orEmpty().sorted(),
                )
            }
    }

    override fun relations(projectId: String): List<ProjectKnowledgeRelation> {
        val r = approvedKnowledgeRelation
        val evidence = Expressions.stringPath("evidence")
        val evidenceIds = query.select(r.id, evidence).from(r).join(r.evidence, evidence)
            .where(r.projectId.eq(projectId)).fetch()
            .groupBy({ requireNotNull(it.get(r.id)) }, { requireNotNull(it.get(evidence)) })
        return query.select(
            r.id, r.source.itemId, r.source.revision, r.target.itemId, r.target.revision,
            r.kind, r.label, r.definitionVersion, r.reason, r.conditions, r.current,
        ).from(r).where(r.projectId.eq(projectId)).orderBy(r.id.asc()).fetch()
            .map { row ->
                val id = requireNotNull(row.get(r.id))
                ProjectKnowledgeRelation(
                    id,
                    KnowledgeReference(
                        requireNotNull(row.get(r.source.itemId)),
                        requireNotNull(row.get(r.source.revision)),
                    ),
                    KnowledgeReference(
                        requireNotNull(row.get(r.target.itemId)),
                        requireNotNull(row.get(r.target.revision)),
                    ),
                    requireNotNull(row.get(r.kind)),
                    requireNotNull(row.get(r.label)),
                    requireNotNull(row.get(r.definitionVersion)),
                    requireNotNull(row.get(r.reason)),
                    row.get(r.conditions),
                    requireNotNull(row.get(r.current)),
                    evidenceIds[id].orEmpty().sorted(),
                )
            }
    }

    override fun evidence(projectId: String): List<ProjectKnowledgeEvidence> {
        val e = approvedKnowledgeEvidence
        return query.select(
            e.id,
            e.noteId,
            e.segmentId,
            e.text,
            e.originalProposalRef.proposalId,
            e.originalProposalRef.revision,
        ).from(e).where(e.projectId.eq(projectId)).orderBy(e.id.asc()).fetch()
            .map { row ->
                ProjectKnowledgeEvidence(
                    requireNotNull(row.get(e.id)),
                    requireNotNull(row.get(e.noteId)),
                    requireNotNull(row.get(e.segmentId)),
                    requireNotNull(row.get(e.text)),
                    row.get(e.originalProposalRef.proposalId)?.let { proposalId ->
                        ProposalKey(proposalId, requireNotNull(row.get(e.originalProposalRef.revision)))
                    },
                )
            }
    }
}

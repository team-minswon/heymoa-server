package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ApprovedKnowledgeRepository
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeItemRevision
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ApprovedKnowledgeItemJpaRepository : JpaRepository<ApprovedKnowledgeItem, String> {
    @EntityGraph(attributePaths = ["evidence"])
    fun findByProjectIdAndId(projectId: String, id: String): ApprovedKnowledgeItem?
}
interface ApprovedKnowledgeRelationJpaRepository : JpaRepository<ApprovedKnowledgeRelation, String> {
    fun findAllByProjectIdAndCurrentTrue(projectId: String): List<ApprovedKnowledgeRelation>
}
interface ApprovedKnowledgeEvidenceJpaRepository : JpaRepository<ApprovedKnowledgeEvidence, String> {
    fun findByProjectIdAndId(projectId: String, id: String): ApprovedKnowledgeEvidence?
}

@Repository
class ApprovedKnowledgeRepositoryImpl(
    private val items: ApprovedKnowledgeItemJpaRepository,
    private val revisions: ApprovedKnowledgeItemRevisionJpaRepository,
    private val relations: ApprovedKnowledgeRelationJpaRepository,
    private val evidence: ApprovedKnowledgeEvidenceJpaRepository,
) : ApprovedKnowledgeRepository {
    override fun findItem(projectId: String, itemId: String): ApprovedKnowledgeItem? =
        items.findByProjectIdAndId(projectId, itemId)
    override fun findEvidence(projectId: String, evidenceId: String): ApprovedKnowledgeEvidence? =
        evidence.findByProjectIdAndId(projectId, evidenceId)
    override fun findCurrentRelations(projectId: String): List<ApprovedKnowledgeRelation> =
        relations.findAllByProjectIdAndCurrentTrue(projectId)
    override fun saveRevision(revision: ApprovedKnowledgeItemRevision): ApprovedKnowledgeItemRevision =
        revisions.save(revision)
    override fun saveItem(item: ApprovedKnowledgeItem): ApprovedKnowledgeItem = items.save(item)
    override fun saveRelation(relation: ApprovedKnowledgeRelation): ApprovedKnowledgeRelation = relations.save(relation)
    override fun saveEvidence(evidence: ApprovedKnowledgeEvidence): ApprovedKnowledgeEvidence =
        this.evidence.save(evidence)
}

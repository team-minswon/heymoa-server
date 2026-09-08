package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ApprovedKnowledgeRepository
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ApprovedKnowledgeItemJpaRepository : JpaRepository<ApprovedKnowledgeItem, String>
interface ApprovedKnowledgeRelationJpaRepository : JpaRepository<ApprovedKnowledgeRelation, String>
interface ApprovedKnowledgeEvidenceJpaRepository : JpaRepository<ApprovedKnowledgeEvidence, String>

@Repository
class ApprovedKnowledgeRepositoryImpl(
    private val items: ApprovedKnowledgeItemJpaRepository,
    private val relations: ApprovedKnowledgeRelationJpaRepository,
    private val evidence: ApprovedKnowledgeEvidenceJpaRepository,
) : ApprovedKnowledgeRepository {
    override fun saveItem(item: ApprovedKnowledgeItem): ApprovedKnowledgeItem = items.save(item)
    override fun saveRelation(relation: ApprovedKnowledgeRelation): ApprovedKnowledgeRelation = relations.save(relation)
    override fun saveEvidence(evidence: ApprovedKnowledgeEvidence): ApprovedKnowledgeEvidence =
        this.evidence.save(evidence)
}

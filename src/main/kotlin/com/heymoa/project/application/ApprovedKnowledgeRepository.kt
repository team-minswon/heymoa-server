package com.heymoa.project.application

import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeItemRevision
import com.heymoa.project.domain.ApprovedKnowledgeRelation

interface ApprovedKnowledgeRepository {
    fun findItem(projectId: String, itemId: String): ApprovedKnowledgeItem?
    fun findEvidence(projectId: String, evidenceId: String): ApprovedKnowledgeEvidence?
    fun findCurrentRelations(projectId: String): List<ApprovedKnowledgeRelation>
    fun saveRevision(revision: ApprovedKnowledgeItemRevision): ApprovedKnowledgeItemRevision
    fun saveItem(item: ApprovedKnowledgeItem): ApprovedKnowledgeItem
    fun saveRelation(relation: ApprovedKnowledgeRelation): ApprovedKnowledgeRelation
    fun saveEvidence(evidence: ApprovedKnowledgeEvidence): ApprovedKnowledgeEvidence
}

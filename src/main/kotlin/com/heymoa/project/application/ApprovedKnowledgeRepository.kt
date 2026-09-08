package com.heymoa.project.application

import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation

interface ApprovedKnowledgeRepository {
    fun saveItem(item: ApprovedKnowledgeItem): ApprovedKnowledgeItem
    fun saveRelation(relation: ApprovedKnowledgeRelation): ApprovedKnowledgeRelation
    fun saveEvidence(evidence: ApprovedKnowledgeEvidence): ApprovedKnowledgeEvidence
}

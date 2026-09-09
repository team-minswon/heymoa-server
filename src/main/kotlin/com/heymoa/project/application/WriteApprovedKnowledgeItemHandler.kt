package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ApprovedKnowledgeItemRevision
import com.heymoa.project.domain.ApprovedKnowledgeItemValues
import com.heymoa.project.domain.KnowledgeReference
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 상위 승인 트랜잭션이 프로젝트 잠금과 권한·승인 판을 확인한 뒤 호출합니다. */
@Component
class WriteApprovedKnowledgeItemHandler(private val knowledge: ApprovedKnowledgeRepository) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        projectId: String,
        reference: KnowledgeReference,
        values: ApprovedKnowledgeItemValues,
        approvalId: String,
    ): KnowledgeReference {
        val item = knowledge.findItem(projectId, reference.itemId) ?: throw ProjectKnowledgeConflictException()
        if (values.evidenceIds.any { knowledge.findEvidence(projectId, it) == null }) {
            throw ProjectKnowledgeConflictException()
        }
        if (!item.revise(reference.revision, values)) return reference
        knowledge.saveRevision(ApprovedKnowledgeItemRevision.capture(item, approvalId))
        knowledge.findCurrentRelations(projectId)
            .filter { it.source == reference || it.target == reference }
            .forEach { it.retire() }
        return KnowledgeReference(reference.itemId, item.revision)
    }
}

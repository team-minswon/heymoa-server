package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 상위 승인 트랜잭션이 프로젝트 잠금과 권한·승인 판을 확인한 뒤 호출합니다. */
@Component
class WriteApprovedKnowledgeRelationHandler(private val knowledge: ApprovedKnowledgeRepository) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(relation: ApprovedKnowledgeRelation): ApprovedKnowledgeRelation {
        for (reference in listOf(relation.source, relation.target)) {
            val item = knowledge.findItem(relation.projectId, reference.itemId)
                ?: throw ProjectKnowledgeConflictException()
            if (!item.current || item.revision != reference.revision) throw ProjectKnowledgeConflictException()
        }
        if (relation.evidenceIds.any { knowledge.findEvidence(relation.projectId, it) == null }) {
            throw ProjectKnowledgeConflictException()
        }
        return knowledge.saveRelation(relation)
    }
}

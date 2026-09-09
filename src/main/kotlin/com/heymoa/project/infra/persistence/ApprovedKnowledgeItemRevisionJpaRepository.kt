package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.ApprovedKnowledgeItemRevision
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository

interface ApprovedKnowledgeItemRevisionJpaRepository : JpaRepository<ApprovedKnowledgeItemRevision, String> {
    @EntityGraph(attributePaths = ["evidence"])
    fun findAllByItemIdOrderByRevision(itemId: String): List<ApprovedKnowledgeItemRevision>
}

package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.proposal.domain.ProposalKey
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "approved_knowledge_evidence")
class ApprovedKnowledgeEvidence private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val segmentId: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val text: String,
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb", updatable = false)
    val originalProposalRef: ProposalKey?,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    companion object {
        fun create(
            projectId: String,
            noteId: String,
            segmentId: String,
            text: String,
            originalProposalRef: ProposalKey? = null,
        ) = ApprovedKnowledgeEvidence(projectId, noteId, segmentId, text, originalProposalRef)
    }
}

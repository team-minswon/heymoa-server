package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.proposal.domain.ProposalKey
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "approved_knowledge_evidence")
class ApprovedKnowledgeEvidence private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvalId: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val segmentId: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val text: String,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "proposalId", column = Column(name = "proposal_id", length = 13, updatable = false)),
        AttributeOverride(name = "revision", column = Column(name = "proposal_revision", updatable = false)),
    )
    val originalProposalRef: ProposalKey?,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    companion object {
        fun create(
            projectId: String,
            approvalId: String,
            noteId: String,
            segmentId: String,
            text: String,
            originalProposalRef: ProposalKey? = null,
        ) = ApprovedKnowledgeEvidence(projectId, approvalId, noteId, segmentId, text, originalProposalRef)
    }
}

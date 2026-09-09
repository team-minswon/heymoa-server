package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.proposal.domain.ProposalKind
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table

@Entity
@Table(name = "approved_knowledge_item_revisions")
class ApprovedKnowledgeItemRevision private constructor(
    @Column(length = 13, nullable = false, updatable = false) val itemId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(length = 13, nullable = false, updatable = false) val approvalId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false) val kind: ProposalKind,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Column(nullable = false, updatable = false) val current: Boolean,
    @Enumerated(EnumType.STRING) @Column(length = 16, updatable = false) val taskStatus: KnowledgeTaskStatus?,
    @Column(columnDefinition = "TEXT", updatable = false) val assigneeText: String?,
    @Column(columnDefinition = "TEXT", updatable = false) val dueText: String?,
    evidenceIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @ElementCollection
    @CollectionTable(
        name = "approved_knowledge_item_revision_evidence",
        joinColumns = [JoinColumn(name = "revision_id")],
    )
    @Column(name = "evidence_id", length = 13, nullable = false)
    protected val evidence: MutableSet<String> = evidenceIds.toMutableSet()

    val snapshot: ApprovedKnowledgeItemValues
        get() = ApprovedKnowledgeItemValues(content, current, taskStatus, assigneeText, dueText, evidence.sorted())

    companion object {
        fun capture(item: ApprovedKnowledgeItem, approvalId: String) = ApprovedKnowledgeItemRevision(
            requireNotNull(item.id),
            item.revision,
            approvalId,
            item.kind,
            item.content,
            item.current,
            item.taskStatus,
            item.assigneeText,
            item.dueText,
            item.evidenceIds,
        )
    }
}

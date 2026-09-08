package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.proposal.domain.ProposalKind
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "approved_knowledge_items")
class ApprovedKnowledgeItem private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false) val kind: ProposalKind,
    @Column(columnDefinition = "TEXT", nullable = false) val content: String,
    @Column(nullable = false) val current: Boolean,
    @Enumerated(EnumType.STRING) @Column(length = 16) val taskStatus: KnowledgeTaskStatus?,
    @Column(columnDefinition = "TEXT") val assigneeText: String?,
    @Column(columnDefinition = "TEXT") val dueText: String?,
    @JdbcTypeCode(SqlTypes.ARRAY) @Column(columnDefinition = "text[]", nullable = false)
    val evidenceIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    val revision: Long = 1

    init {
        require(content.isNotBlank())
        require((kind == ProposalKind.ACTION_ITEM) == (taskStatus != null))
        require(evidenceIds.distinct().size == evidenceIds.size)
    }

    companion object {
        fun create(
            projectId: String,
            kind: ProposalKind,
            content: String,
            current: Boolean = true,
            taskStatus: KnowledgeTaskStatus? = null,
            assigneeText: String? = null,
            dueText: String? = null,
            evidenceIds: List<String> = emptyList(),
        ) = ApprovedKnowledgeItem(
            projectId,
            kind,
            content,
            current,
            taskStatus,
            assigneeText,
            dueText,
            evidenceIds.toList(),
        )
    }
}

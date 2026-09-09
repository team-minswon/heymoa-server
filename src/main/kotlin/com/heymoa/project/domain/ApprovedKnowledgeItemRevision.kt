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
@Table(name = "approved_knowledge_item_revisions")
class ApprovedKnowledgeItemRevision private constructor(
    @Column(length = 13, nullable = false, updatable = false) val itemId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false) val kind: ProposalKind,
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val snapshot: ApprovedKnowledgeItemValues,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    companion object {
        fun capture(item: ApprovedKnowledgeItem) = ApprovedKnowledgeItemRevision(
            requireNotNull(item.id),
            item.revision,
            item.kind,
            item.values(),
        )
    }
}

package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.KnowledgeReference
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table

@Entity
@Table(name = "project_summary_statement_sources")
class ProjectSummaryStatementSource private constructor(
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val type: ProjectSummarySourceType,
    @Column(updatable = false) val revision: Long?,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "item_id", length = 13, updatable = false)),
        AttributeOverride(name = "revision", column = Column(name = "item_revision", updatable = false)),
    )
    val item: KnowledgeReference?,
    evidence: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @ElementCollection
    @CollectionTable(
        name = "project_summary_statement_source_evidence",
        joinColumns = [JoinColumn(name = "source_id")],
    )
    @Column(name = "segment_id", length = 13, nullable = false)
    protected val evidenceRows: MutableSet<String> = evidence.toMutableSet()

    val evidence: List<String>
        get() = evidenceRows.sorted()

    fun toValue() = ProjectSummaryContent.Source(type, revision, item, evidence)

    companion object {
        fun of(source: ProjectSummaryContent.Source) =
            ProjectSummaryStatementSource(source.type, source.revision, source.item, source.evidence)
    }
}

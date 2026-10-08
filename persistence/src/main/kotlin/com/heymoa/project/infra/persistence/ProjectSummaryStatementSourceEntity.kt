package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySourceType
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

/** 요약 진술의 소스(설명 또는 승인 항목)와 근거 발화의 JPA 매핑이다. 한 번 넣으면 바뀌지 않는다. */
@Entity
@Table(name = "project_summary_statement_sources")
class ProjectSummaryStatementSourceEntity private constructor(
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val type: ProjectSummarySourceType,
    @Column(updatable = false) val revision: Long?,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "item_id", length = 13, updatable = false)),
        AttributeOverride(name = "revision", column = Column(name = "item_revision", updatable = false)),
    )
    val item: KnowledgeReferenceEmbeddable?,
    evidence: List<String>,
) : AuditableJpaEntity() {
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

    companion object {
        fun from(source: ProjectSummaryContent.Source) = ProjectSummaryStatementSourceEntity(
            source.type,
            source.revision,
            source.item?.let(KnowledgeReferenceEmbeddable::from),
            source.evidence,
        )
    }
}

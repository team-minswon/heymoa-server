package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table

@Entity
@Table(name = "approved_knowledge_relations")
class ApprovedKnowledgeRelation private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvalId: String,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "source_item_id", length = 13, nullable = false)),
        AttributeOverride(name = "revision", column = Column(name = "source_revision", nullable = false)),
    )
    val source: KnowledgeReference,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "target_item_id", length = 13, nullable = false)),
        AttributeOverride(name = "revision", column = Column(name = "target_revision", nullable = false)),
    )
    val target: KnowledgeReference,
    @Column(columnDefinition = "TEXT", nullable = false) val kind: String,
    @Column(columnDefinition = "TEXT", nullable = false) val label: String,
    @Column(nullable = false) val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false) val reason: String,
    @Column(columnDefinition = "TEXT") val conditions: String?,
    current: Boolean,
    evidenceIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var current: Boolean = current
        protected set

    @ElementCollection
    @CollectionTable(name = "approved_knowledge_relation_evidence", joinColumns = [JoinColumn(name = "relation_id")])
    @Column(name = "evidence_id", length = 13, nullable = false)
    protected val evidence: MutableSet<String> = evidenceIds.toMutableSet()

    val evidenceIds: List<String>
        get() = evidence.sorted()

    fun retire() {
        current = false
    }

    init {
        require(kind.isNotBlank() && label.isNotBlank() && reason.isNotBlank()) { "관계 종류·이름·이유는 비울 수 없습니다." }
        require(definitionVersion > 0) { "정의 버전은 1 이상입니다." }
        require(conditions?.isBlank() != true) { "조건은 공백일 수 없습니다." }
        require(evidenceIds.distinct().size == evidenceIds.size) { "근거 ID 가 중복됩니다." }
    }

    companion object {
        fun create(
            projectId: String,
            approvalId: String,
            source: KnowledgeReference,
            target: KnowledgeReference,
            kind: String,
            label: String,
            definitionVersion: Long,
            reason: String,
            conditions: String? = null,
            current: Boolean = true,
            evidenceIds: List<String> = emptyList(),
        ) = ApprovedKnowledgeRelation(
            projectId, approvalId, source, target, kind, label, definitionVersion, reason, conditions,
            current, evidenceIds.toList(),
        )
    }
}

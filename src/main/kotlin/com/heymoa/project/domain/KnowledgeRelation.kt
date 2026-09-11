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

/** 확정이 분석 결과에서 저장한 관계. 바뀌지 않고, 두 끝점이 현재면 현재다 — 현재성은 조회가 끝점에서 계산한다. */
@Entity
@Table(name = "knowledge_relations")
class KnowledgeRelation private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvalId: String,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "kind", column = Column(name = "source_kind", length = 8, nullable = false)),
        AttributeOverride(name = "id", column = Column(name = "source_id", length = 13, nullable = false)),
    )
    val source: KnowledgeEndpoint,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "kind", column = Column(name = "target_kind", length = 8, nullable = false)),
        AttributeOverride(name = "id", column = Column(name = "target_id", length = 13, nullable = false)),
    )
    val target: KnowledgeEndpoint,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val kind: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val label: String,
    @Column(nullable = false, updatable = false) val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val reason: String,
    @Column(columnDefinition = "TEXT", updatable = false) val conditions: String?,
    evidenceSegmentIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @ElementCollection
    @CollectionTable(name = "knowledge_relation_evidence", joinColumns = [JoinColumn(name = "relation_id")])
    @Column(name = "segment_id", length = 13, nullable = false)
    protected val evidence: MutableSet<String> = evidenceSegmentIds.toMutableSet()

    val evidenceIds: List<String>
        get() = evidence.sorted()

    init {
        require(kind.isNotBlank() && label.isNotBlank() && reason.isNotBlank()) { "관계 종류·이름·이유는 비울 수 없습니다." }
        require(definitionVersion > 0) { "정의 버전은 1 이상입니다." }
        require(conditions?.isBlank() != true) { "조건은 공백일 수 없습니다." }
        require(evidenceSegmentIds.distinct().size == evidenceSegmentIds.size) { "근거 발화가 중복됩니다." }
        require(source != target) { "관계의 두 끝점이 같습니다." }
    }

    fun touches(endpointId: String) = source.id == endpointId || target.id == endpointId

    companion object {
        fun create(
            projectId: String,
            approvalId: String,
            source: KnowledgeEndpoint,
            target: KnowledgeEndpoint,
            kind: String,
            label: String,
            definitionVersion: Long,
            reason: String,
            conditions: String? = null,
            evidenceSegmentIds: List<String> = emptyList(),
        ) = KnowledgeRelation(
            projectId, approvalId, source, target, kind, label, definitionVersion, reason, conditions,
            evidenceSegmentIds.toList(),
        )
    }
}

package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.KnowledgeRelation
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import org.hibernate.annotations.Fetch
import org.hibernate.annotations.FetchMode
import java.time.Instant

/** 관계의 JPA 매핑이다. 내용은 넣을 때만 쓰고, 바뀌는 것은 닫힌 시각([endedAt]) 하나다. 도메인 모델은 [KnowledgeRelation] 이다. */
@Entity
@Table(name = "knowledge_relations")
class KnowledgeRelationEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvalId: String,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "kind", column = Column(name = "source_kind", length = 8, nullable = false)),
        AttributeOverride(name = "id", column = Column(name = "source_id", length = 13, nullable = false)),
    )
    val source: KnowledgeEndpointEmbeddable,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "kind", column = Column(name = "target_kind", length = 8, nullable = false)),
        AttributeOverride(name = "id", column = Column(name = "target_id", length = 13, nullable = false)),
    )
    val target: KnowledgeEndpointEmbeddable,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val kind: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val label: String,
    @Column(nullable = false, updatable = false) val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", updatable = false) val reason: String?,
    @Column(columnDefinition = "TEXT", updatable = false) val conditions: String?,
    evidenceSegmentIds: List<String>,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    /** 모델이 근거를 들고 있으므로 엔티티를 읽을 때 같이 읽는다(트랜잭션 밖에서 모델로 옮겨도 열려 있다). */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "knowledge_relation_evidence", joinColumns = [JoinColumn(name = "relation_id")])
    @Column(name = "segment_id", length = 13, nullable = false)
    protected val evidence: MutableSet<String> = evidenceSegmentIds.toMutableSet()

    var endedAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
    fun reflect(relation: KnowledgeRelation) {
        endedAt = relation.endedAt
    }

    fun toDomain(): KnowledgeRelation = KnowledgeRelation.restore(
        id = requireNotNull(id) { "저장되지 않은 관계 엔티티는 도메인 모델로 옮길 수 없습니다" },
        projectId = projectId,
        approvalId = approvalId,
        source = source.toDomain(),
        target = target.toDomain(),
        kind = kind,
        label = label,
        definitionVersion = definitionVersion,
        reason = reason,
        conditions = conditions,
        evidenceSegmentIds = evidence.toList(),
        endedAt = endedAt,
    )

    companion object {
        fun from(relation: KnowledgeRelation): KnowledgeRelationEntity = KnowledgeRelationEntity(
            relation.projectId,
            relation.approvalId,
            KnowledgeEndpointEmbeddable.from(relation.source),
            KnowledgeEndpointEmbeddable.from(relation.target),
            relation.kind,
            relation.label,
            relation.definitionVersion,
            relation.reason,
            relation.conditions,
            relation.evidenceIds,
        ).also { it.reflect(relation) }
    }
}

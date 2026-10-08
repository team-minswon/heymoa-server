package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventType
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 관계 사건의 JPA 매핑이다. 덧붙이기만 해서 `reflect` 가 없고, id 는 DB 시퀀스(IDENTITY)다. */
@Entity
@Table(name = "relation_events")
class RelationEventEntity private constructor(
    @Column(name = "note_id", length = 13, nullable = false, updatable = false)
    val noteId: String,
    @Column(nullable = false, updatable = false)
    val sequence: Long,
    @Column(name = "cycle_key", length = 13, nullable = false, updatable = false)
    val cycleKey: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false, updatable = false)
    val type: RelationEventType,
    @Enumerated(EnumType.STRING)
    @Column(length = 8, nullable = false, updatable = false)
    val actor: RelationEventActor,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(
            name = "proposalId",
            column = Column(name = "source_proposal_id", length = 13, nullable = false),
        ),
        AttributeOverride(name = "revision", column = Column(name = "source_revision", nullable = false)),
    )
    val source: ProposalKeyColumns,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(
            name = "proposalId",
            column = Column(name = "target_proposal_id", length = 13, nullable = false),
        ),
        AttributeOverride(name = "revision", column = Column(name = "target_revision", nullable = false)),
    )
    val target: ProposalKeyColumns,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false)
    val kind: String,
    @Column(name = "definition_version", nullable = false, updatable = false)
    val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false)
    val label: String,
    @Column(columnDefinition = "TEXT", updatable = false)
    val reason: String?,
    @Embedded
    val origin: RelationOriginColumns?,
) : AuditableJpaEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false, updatable = false)
    val id: Long? = null

    fun toDomain(): RelationEvent = RelationEvent.restore(
        id = requireNotNull(id) { "저장되지 않은 관계 사건 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        sequence = sequence,
        cycleKey = cycleKey,
        type = type,
        actor = actor,
        source = source.toDomain(),
        target = target.toDomain(),
        kind = kind,
        definitionVersion = definitionVersion,
        label = label,
        reason = reason,
        origin = origin?.toDomain(),
    )

    companion object {
        fun from(event: RelationEvent): RelationEventEntity = RelationEventEntity(
            event.noteId,
            event.sequence,
            event.cycleKey,
            event.type,
            event.actor,
            ProposalKeyColumns.from(event.source),
            ProposalKeyColumns.from(event.target),
            event.kind,
            event.definitionVersion,
            event.label,
            event.reason,
            event.origin?.let(RelationOriginColumns::from),
        )
    }
}

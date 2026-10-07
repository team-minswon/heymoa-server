package com.heymoa.proposal.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.RelationKey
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

/**
 * 회의 안 관계에 일어난 사건 하나입니다. 덧붙이기만 하고 고치지 않습니다. [sequence] 는 노트마다 1부터이고 노트 잠금 안에서 매깁니다.
 *
 * 끝점은 판정 당시의 명제 판입니다. 그 뒤 명제가 고쳐져도 사건은 그대로이고, 관계는 [ProposalKey.proposalId] 로 이어집니다.
 */
@Entity
@Table(name = "relation_events")
class RelationEvent private constructor(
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
    val source: ProposalKey,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(
            name = "proposalId",
            column = Column(name = "target_proposal_id", length = 13, nullable = false),
        ),
        AttributeOverride(name = "revision", column = Column(name = "target_revision", nullable = false)),
    )
    val target: ProposalKey,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false)
    val kind: String,
    @Column(name = "definition_version", nullable = false, updatable = false)
    val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false)
    val label: String,
    @Column(columnDefinition = "TEXT", updatable = false)
    val reason: String?,
    @Embedded
    val origin: RelationOrigin?,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false, updatable = false)
    val id: Long? = null

    init {
        require(sequence > 0) { "순번은 1부터입니다." }
        require(kind.isNotBlank() && label.isNotBlank()) { "관계 종류 · 이름은 비울 수 없습니다." }
        require(definitionVersion > 0) { "정의 버전은 1 이상입니다." }
        require(source.proposalId != target.proposalId) { "관계의 두 끝점이 같은 명제입니다." }
    }

    /** 관계 키입니다. 판과 무관하게 양 끝 명제와 종류로 같은 관계인지 가립니다. */
    val relationKey: RelationKey get() = RelationKey(source.proposalId, target.proposalId, kind)

    companion object {
        /** 오래된 순서의 사건을 접어, 지금 열린 관계마다 그 관계를 연 사건을 냅니다. 연 순서를 지킵니다. */
        fun open(events: List<RelationEvent>): List<RelationEvent> {
            val latest = linkedMapOf<RelationKey, RelationEvent>()
            events.filter { it.type.opens != null }.forEach { latest[it.relationKey] = it }
            return latest.values.filter { it.type.opens == true }.sortedBy { it.sequence }
        }

        fun create(noteId: String, sequence: Long, cycleKey: String, draft: RelationEventDraft) = RelationEvent(
            noteId,
            sequence,
            cycleKey,
            draft.type,
            draft.actor,
            draft.source,
            draft.target,
            draft.kind,
            draft.definitionVersion,
            draft.label,
            draft.reason,
            draft.origin,
        )
    }
}

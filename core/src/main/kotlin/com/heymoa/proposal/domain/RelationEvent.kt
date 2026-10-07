package com.heymoa.proposal.domain

import com.heymoa.shared.domain.RelationKey

/**
 * 회의 안 관계에 일어난 사건 하나입니다. 덧붙이기만 하고 고치지 않습니다. [sequence] 는 노트마다 1부터이고 노트 잠금 안에서 매깁니다.
 *
 * 끝점은 판정 당시의 명제 판입니다. 그 뒤 명제가 고쳐져도 사건은 그대로이고, 관계는 [ProposalKey.proposalId] 로 이어집니다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-985). [id] 는 저장 전에는 null 이다.
 */
class RelationEvent private constructor(
    val id: Long?,
    val noteId: String,
    val sequence: Long,
    val cycleKey: String,
    val type: RelationEventType,
    val actor: RelationEventActor,
    val source: ProposalKey,
    val target: ProposalKey,
    val kind: String,
    val definitionVersion: Long,
    val label: String,
    val reason: String?,
    val origin: RelationOrigin?,
) {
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
            null,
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: Long,
            noteId: String,
            sequence: Long,
            cycleKey: String,
            type: RelationEventType,
            actor: RelationEventActor,
            source: ProposalKey,
            target: ProposalKey,
            kind: String,
            definitionVersion: Long,
            label: String,
            reason: String?,
            origin: RelationOrigin?,
        ) = RelationEvent(
            id,
            noteId,
            sequence,
            cycleKey,
            type,
            actor,
            source,
            target,
            kind,
            definitionVersion,
            label,
            reason,
            origin,
        )
    }
}

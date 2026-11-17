package com.heymoa.proposal.domain

import com.heymoa.shared.domain.RelationKey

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

    val relationKey: RelationKey get() = RelationKey(source.proposalId, target.proposalId, kind)

    companion object {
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

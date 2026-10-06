package com.heymoa.proposal.domain

/** 아직 순번을 받지 않은 사건입니다. 덧붙이기가 끝점을 대조한 뒤 [RelationEvent] 가 됩니다. */
data class RelationEventDraft(
    val type: RelationEventType,
    val actor: RelationEventActor,
    val source: ProposalKey,
    val target: ProposalKey,
    val kind: String,
    val definitionVersion: Long,
    val label: String,
    val reason: String?,
    val origin: RelationOrigin?,
)

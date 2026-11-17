package com.heymoa.proposal.domain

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

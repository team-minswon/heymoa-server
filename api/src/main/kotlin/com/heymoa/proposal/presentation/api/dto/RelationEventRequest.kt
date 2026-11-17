package com.heymoa.proposal.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

data class RelationEventRequest(
    val type: RelationEventType,
    val actor: RelationEventActor,
    @field:Valid val source: RelationEndpointRequest,
    @field:Valid val target: RelationEndpointRequest,
    @field:NormalizedNotBlank val kind: String,
    @field:Min(1) val definitionVersion: Long,
    @field:NormalizedNotBlank val label: String,
    val reason: String? = null,
    @field:Valid val origin: RelationOriginRequest? = null,
) {
    fun toDraft() = RelationEventDraft(
        type,
        actor,
        source.toKey(),
        target.toKey(),
        kind,
        definitionVersion,
        label,
        reason?.takeIf { it.isNotBlank() },
        origin?.toOrigin(),
    )
}

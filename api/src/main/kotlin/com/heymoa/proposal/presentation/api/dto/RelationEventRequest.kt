package com.heymoa.proposal.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * 관계 본문 `{source, target, kind, definitionVersion, label}` 에 사건 종류와 행위자를 더한 것입니다.
 * [reason] 은 heymoa-ai 가 남긴 값을 그대로 담습니다.
 */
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

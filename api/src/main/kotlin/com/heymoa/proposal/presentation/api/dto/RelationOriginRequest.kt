package com.heymoa.proposal.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.proposal.domain.RelationOrigin
import jakarta.validation.Valid

data class RelationOriginRequest(
    @field:Valid val source: RelationEndpointRequest,
    @field:Valid val target: RelationEndpointRequest,
    @field:NormalizedNotBlank val kind: String,
) {
    fun toOrigin() = RelationOrigin(source.toKey(), target.toKey(), kind)
}

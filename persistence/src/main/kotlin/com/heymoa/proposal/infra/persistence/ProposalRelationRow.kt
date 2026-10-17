package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.querydsl.core.annotations.QueryProjection

data class ProposalRelationRow @QueryProjection constructor(val event: RelationEventEntity, val current: Boolean) {
    fun toProjection() = ProposalRelationProjection(event.toDomain(), current)
}

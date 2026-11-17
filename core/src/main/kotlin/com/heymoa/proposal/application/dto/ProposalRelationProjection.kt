package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationEvent

data class ProposalRelationProjection(val event: RelationEvent, val current: Boolean)

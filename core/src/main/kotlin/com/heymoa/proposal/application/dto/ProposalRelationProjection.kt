package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationEvent

/** 관계를 연 사건과, 지금도 그 사건이 여는 상태인지를 구분합니다. */
data class ProposalRelationProjection(val event: RelationEvent, val current: Boolean)

package com.heymoa.proposal.infra.persistence

import com.querydsl.core.annotations.QueryProjection

data class ProposalOriginRow @QueryProjection constructor(val proposalId: String, val originChangeId: Long)

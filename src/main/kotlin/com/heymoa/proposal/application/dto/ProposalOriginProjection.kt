package com.heymoa.proposal.application.dto

import com.querydsl.core.annotations.QueryProjection

data class ProposalOriginProjection @QueryProjection constructor(val proposalId: String, val originChangeId: Long)

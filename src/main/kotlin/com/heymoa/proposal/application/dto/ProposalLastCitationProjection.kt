package com.heymoa.proposal.application.dto

import com.querydsl.core.annotations.QueryProjection

data class ProposalLastCitationProjection @QueryProjection constructor(val proposalId: String, val sequence: Long)

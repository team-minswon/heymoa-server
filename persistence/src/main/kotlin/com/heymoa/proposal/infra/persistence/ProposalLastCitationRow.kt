package com.heymoa.proposal.infra.persistence

import com.querydsl.core.annotations.QueryProjection

data class ProposalLastCitationRow @QueryProjection constructor(val proposalId: String, val sequence: Long)

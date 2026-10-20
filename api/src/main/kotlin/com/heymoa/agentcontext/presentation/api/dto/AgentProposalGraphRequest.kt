package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentProposalGraphQuery
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.shared.domain.ProposalKind

data class AgentProposalGraphRequest(
    val proposalIds: List<String> = emptyList(),
    val direction: RelationDirection = RelationDirection.BOTH,
    val kinds: List<String> = emptyList(),
    val hops: Int = 1,
    val limit: Int? = null,
    val currentOnly: Boolean = true,
    val afterSequence: Long = 0,
    val targetProposalIds: Set<String> = emptySet(),
    val targetKind: ProposalKind? = null,
    val stopOnTarget: Boolean = true,
) {
    fun toQuery() = AgentProposalGraphQuery(
        proposalIds,
        direction,
        kinds,
        hops,
        limit,
        currentOnly,
        afterSequence,
        targetProposalIds,
        targetKind,
        stopOnTarget,
    )
}

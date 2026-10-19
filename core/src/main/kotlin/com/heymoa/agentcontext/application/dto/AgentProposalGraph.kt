package com.heymoa.agentcontext.application.dto

import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.shared.domain.ProposalKind

data class AgentProposalGraphQuery(
    val proposalIds: List<String>,
    val direction: RelationDirection = RelationDirection.BOTH,
    val kinds: List<String> = emptyList(),
    val hops: Int = 1,
    val limit: Int? = null,
    val currentOnly: Boolean = true,
    val afterSequence: Long = 0,
    val targetProposalIds: Set<String> = emptySet(),
    val targetKind: ProposalKind? = null,
    val stopOnTarget: Boolean = true,
)

data class TraversedProposalRelation(val hop: Int, val relation: ProposalRelationProjection)

data class ProposalGraphContinuation(
    val proposalIds: List<String>,
    val afterSequence: Long,
    val remainingHops: Int,
    val hopOffset: Int,
)

data class AgentProposalGraph(
    val relations: List<TraversedProposalRelation>,
    val proposals: List<Proposal>,
    val matchedProposalIds: Set<String>,
    val reachedDepth: Int,
    val stopReason: KnowledgeTraversalStop,
    val continuations: List<ProposalGraphContinuation>,
    val relationQueries: Int,
)

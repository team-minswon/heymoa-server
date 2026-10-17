package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentProposalGraph
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.proposal.presentation.api.dto.RelationEndpointResponse

data class AgentProposalGraphResponse(
    val relations: List<Relation>,
    val proposals: List<AgentProposalResponse>,
    val matchedProposalIds: Set<String>,
    val reachedDepth: Int,
    val stopReason: KnowledgeTraversalStop,
    val truncated: Boolean,
    val continuations: List<Continuation>,
    val relationQueries: Int,
) {
    data class Relation(
        val hop: Int,
        val sequence: Long,
        val source: RelationEndpointResponse,
        val target: RelationEndpointResponse,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String?,
        val current: Boolean,
    )

    data class Continuation(
        val proposalIds: List<String>,
        val afterSequence: Long,
        val remainingHops: Int,
        val hopOffset: Int,
    )

    companion object {
        fun from(result: AgentProposalGraph) = AgentProposalGraphResponse(
            result.relations.map { traversed ->
                val event = traversed.relation.event
                Relation(
                    traversed.hop, event.sequence,
                    RelationEndpointResponse.from(
                        event.source,
                    ),
                    RelationEndpointResponse.from(event.target),
                    event.kind, event.label, event.definitionVersion, event.reason, traversed.relation.current,
                )
            },
            result.proposals.map(AgentProposalResponse::from),
            result.matchedProposalIds,
            result.reachedDepth,
            result.stopReason,
            result.continuations.isNotEmpty(),
            result.continuations.map { Continuation(it.proposalIds, it.afterSequence, it.remainingHops, it.hopOffset) },
            result.relationQueries,
        )
    }
}

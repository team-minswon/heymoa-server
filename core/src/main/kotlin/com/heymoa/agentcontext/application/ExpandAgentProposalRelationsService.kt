package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentProposalGraph
import com.heymoa.agentcontext.application.dto.AgentProposalGraphQuery
import com.heymoa.agentcontext.application.dto.ProposalGraphContinuation
import com.heymoa.agentcontext.application.dto.TraversedProposalRelation
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.shared.infra.AgentQueryProperties
import com.heymoa.shared.infra.ProjectKnowledgeTraversalProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ExpandAgentProposalRelationsService(
    private val proposals: ProposalQueryDao,
    private val relations: RelationEventQueryDao,
    private val properties: AgentQueryProperties,
    private val traversal: ProjectKnowledgeTraversalProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, query: AgentProposalGraphQuery): AgentProposalGraph {
        val limit = query.limit ?: properties.defaultLimit
        if (query.proposalIds.isEmpty() || query.proposalIds.size > traversal.maxFrontier ||
            query.proposalIds.size > properties.maxNodes || query.targetProposalIds.size > properties.maxCandidates ||
            query.hops !in 1..traversal.maxHops || limit !in 1..minOf(properties.maxLimit, traversal.maxRelations) ||
            query.afterSequence < 0
        ) {
            throw AgentQueryInvalidException()
        }
        val required = query.proposalIds.toSet() + query.targetProposalIds
        val heads = proposals.page(noteId, true, null, null, null, required.size, proposalIds = required)
        if (heads.map { it.key.proposalId }.toSet() != required) throw AgentQueryItemNotFoundException()
        val roots = query.proposalIds.toSet()
        val keys = heads.filter { it.key.proposalId in roots }.mapTo(mutableSetOf()) { it.key }
        val visited = roots.toMutableSet()
        var current = roots
        val found = linkedMapOf<Long, TraversedProposalRelation>()
        val matched = mutableSetOf<String>()
        val pending = mutableListOf<ProposalGraphContinuation>()
        var reached = 0
        var queries = 0
        var stop = KnowledgeTraversalStop.EXHAUSTED
        val started = System.nanoTime()
        fun match(ids: Set<String>) {
            if (query.targetProposalIds.isEmpty() && query.targetKind == null) return
            val candidates = proposals.page(noteId, true, query.targetKind, null, null, ids.size, proposalIds = ids)
            matched +=
                candidates.map { it.key.proposalId }.filter {
                    query.targetProposalIds.isEmpty() ||
                        it in query.targetProposalIds
                }
        }
        fun defer(ids: Set<String>, after: Long, hops: Int, offset: Int) {
            pending +=
                ids.toList().chunked(traversal.maxFrontier).map { ProposalGraphContinuation(it, after, hops, offset) }
        }
        match(roots)
        if (query.stopOnTarget && matched.isNotEmpty()) stop = KnowledgeTraversalStop.TARGET_FOUND
        for (hop in 1..query.hops) {
            if (current.isEmpty() || (query.stopOnTarget && matched.isNotEmpty())) break
            val after = if (hop == 1) query.afterSequence else 0
            stop = when {
                queries >= properties.maxRelationQueries -> KnowledgeTraversalStop.QUERY_LIMIT

                (System.nanoTime() - started) / 1_000_000 >= properties.maxTraversalMillis ->
                    KnowledgeTraversalStop.TIME_LIMIT

                else -> KnowledgeTraversalStop.EXHAUSTED
            }
            if (stop != KnowledgeTraversalStop.EXHAUSTED) {
                defer(current, after, query.hops - hop + 1, hop - 1)
                break
            }
            val rows = relations.touching(
                noteId,
                current,
                query.direction != RelationDirection.INCOMING,
                query.direction != RelationDirection.OUTGOING,
                query.kinds,
                query.currentOnly,
                after,
                limit + 1,
            )
            queries++
            reached = hop
            val next = linkedSetOf<String>()
            var consumed = after
            for (row in rows.filter { it.event.sequence !in found }) {
                if (found.size >= limit) {
                    stop = KnowledgeTraversalStop.LIMIT
                    break
                }
                val added = setOf(row.event.source, row.event.target) - keys
                if (keys.size + added.size > properties.maxNodes) {
                    stop = KnowledgeTraversalStop.NODE_LIMIT
                    break
                }
                keys += added
                found[row.event.sequence] = TraversedProposalRelation(hop, row)
                consumed = row.event.sequence
                next += setOf(row.event.source.proposalId, row.event.target.proposalId) - visited
            }
            visited += next
            if (next.isNotEmpty()) match(next)
            if (stop == KnowledgeTraversalStop.LIMIT || stop == KnowledgeTraversalStop.NODE_LIMIT) {
                defer(current, consumed, query.hops - hop + 1, hop - 1)
                if (next.isNotEmpty() && hop < query.hops) defer(next, 0, query.hops - hop, hop)
                break
            }
            if (query.stopOnTarget && matched.isNotEmpty()) {
                stop = KnowledgeTraversalStop.TARGET_FOUND
                break
            }
            current = next
            if (hop == query.hops && current.isNotEmpty()) stop = KnowledgeTraversalStop.DEPTH
        }
        return AgentProposalGraph(
            found.values.toList(),
            proposals.revisionsByKeys(noteId, keys),
            matched,
            reached,
            stop,
            pending,
            queries,
        )
    }
}

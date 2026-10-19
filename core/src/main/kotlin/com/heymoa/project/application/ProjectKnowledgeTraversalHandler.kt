package com.heymoa.project.application

import com.heymoa.project.application.dto.KnowledgeTraversalContinuation
import com.heymoa.project.application.dto.KnowledgeTraversalOptions
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.shared.infra.ProjectKnowledgeTraversalProperties
import org.springframework.stereotype.Component

@Component
class ProjectKnowledgeTraversalHandler(
    private val dao: ProjectKnowledgeQueryDao,
    private val properties: ProjectKnowledgeTraversalProperties,
) {
    fun requireWithinBudget(query: ProjectKnowledgeRelationsQuery) {
        if (query.hops !in 1..properties.maxHops || query.limit !in 1..properties.maxRelations ||
            query.itemIds.isEmpty() || query.itemIds.size > properties.maxFrontier
        ) {
            throw ProjectKnowledgeTraversalInvalidException()
        }
    }

    fun traverse(
        projectId: String,
        frontier: Set<String>,
        query: ProjectKnowledgeRelationsQuery,
        approvalVersion: Long,
        options: KnowledgeTraversalOptions = KnowledgeTraversalOptions(),
        match: ((List<ProjectKnowledgeItem>) -> Set<String>)? = null,
    ): ProjectKnowledgeRelationsResult {
        val found = LinkedHashMap<String, TraversedKnowledgeRelation>()
        val visited = frontier.toMutableSet()
        val matched = mutableSetOf<String>()
        val continuations = mutableListOf<KnowledgeTraversalContinuation>()
        var current = frontier
        var reached = 0
        var queries = 0
        var stop = KnowledgeTraversalStop.EXHAUSTED
        var truncatedAtHop: Int? = null
        val started = System.nanoTime()

        fun defer(ids: Set<String>, after: String?, hops: Int, offset: Int) {
            continuations += ids.toList().chunked(properties.maxFrontier).map {
                KnowledgeTraversalContinuation(it, after, hops, offset)
            }
        }
        fun matches(ids: Set<String>) {
            if (match != null && ids.isNotEmpty()) {
                matched += match(dao.itemsByIds(projectId, ids, withEvidence = false, noteIds = options.noteIds))
            }
        }
        matches(frontier)
        if (options.stopOnTarget && matched.isNotEmpty()) stop = KnowledgeTraversalStop.TARGET_FOUND

        for (hop in 1..query.hops) {
            if (current.isEmpty() || (options.stopOnTarget && matched.isNotEmpty())) break
            val after = options.afterRelationId.takeIf { hop == 1 }
            stop = when {
                queries >= options.maxQueries -> KnowledgeTraversalStop.QUERY_LIMIT
                (System.nanoTime() - started) / 1_000_000 >= options.maxMillis -> KnowledgeTraversalStop.TIME_LIMIT
                else -> KnowledgeTraversalStop.EXHAUSTED
            }
            if (stop != KnowledgeTraversalStop.EXHAUSTED) {
                truncatedAtHop = hop
                defer(current, after, query.hops - hop + 1, hop - 1)
                break
            }
            val rows = dao.relationsTouching(
                projectId,
                current,
                query.direction,
                query.kinds,
                query.currentOnly,
                query.limit + 1,
                after,
                options.noteIds,
            )
            queries++
            reached = hop
            val fresh = rows.filter { it.id !in found }
            val next = linkedSetOf<String>()
            var consumed = after
            for (relation in fresh) {
                if (found.size >= query.limit) {
                    stop = KnowledgeTraversalStop.LIMIT
                    break
                }
                val newIds = setOf(relation.source.itemId, relation.target.itemId) - visited - next
                if (visited.size + next.size + newIds.size > options.maxNodes) {
                    stop = KnowledgeTraversalStop.NODE_LIMIT
                    break
                }
                found[relation.id] = TraversedKnowledgeRelation(hop, relation)
                consumed = relation.id
                next += newIds
            }
            visited += next
            matches(next)
            if (stop == KnowledgeTraversalStop.LIMIT || stop == KnowledgeTraversalStop.NODE_LIMIT) {
                truncatedAtHop = hop
                defer(current, consumed, query.hops - hop + 1, hop - 1)
                if (next.isNotEmpty() && hop < query.hops) {
                    defer(next, null, query.hops - hop, hop)
                }
                break
            }
            if (options.stopOnTarget && matched.isNotEmpty()) {
                stop = KnowledgeTraversalStop.TARGET_FOUND
                break
            }
            current = next
            if (hop == query.hops && current.isNotEmpty()) stop = KnowledgeTraversalStop.DEPTH
        }
        val endpoints = found.values.flatMapTo(mutableSetOf()) {
            listOf(it.relation.source.itemId, it.relation.target.itemId)
        }
        if (options.includeRoots) endpoints += frontier
        return ProjectKnowledgeRelationsResult(
            approvalVersion, found.values.toList(),
            dao.itemsByIds(projectId, endpoints, withEvidence = false, noteIds = options.noteIds),
            truncatedAtHop != null, truncatedAtHop, stop, reached, continuations, matched, queries,
        )
    }
}

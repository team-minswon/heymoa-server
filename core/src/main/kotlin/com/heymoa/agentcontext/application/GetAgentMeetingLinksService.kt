package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentMeetingLinks
import com.heymoa.agentcontext.application.dto.AgentMeetingLinksQuery
import com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.RelationsCallbackSelection
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectMeetingLinkAssembly
import com.heymoa.project.application.ProjectMeetingLinkTargetQueryDao
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingLinksService(
    private val meetings: EndedMeetingQueryDao,
    private val reader: MeetingRelationsResultReader,
    private val proposals: ProposalQueryDao,
    private val agendas: AgendaQueryDao,
    private val properties: AgentQueryProperties,
    private val summaries: MeetingSummaryReader,
    private val agendaLinks: ReadMeetingAgendaLinksHandler,
    private val targets: ProjectMeetingLinkTargetQueryDao,
    private val knowledge: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        projectId: String,
        sourceNoteId: String,
        noteIds: Set<String>?,
        query: AgentMeetingLinksQuery,
    ): AgentMeetingLinks {
        val size = query.limit ?: properties.defaultLimit
        if (isInvalid(query, size)) throw AgentQueryInvalidException()
        val source = meetings.headers(projectId, noteIds, null, null, 1, setOf(sourceNoteId)).singleOrNull()
            ?: throw AgentQueryItemNotFoundException()
        val read = CallbackRead(sourceNoteId, query)
        val stop = read.walkToLinks() ?: read.loadPinnedResults()
        if (stop != null) return read.partial(source, query.afterLinkIndex, stop)
        return select(projectId, source, noteIds, read, query, size)
    }

    private fun isInvalid(query: AgentMeetingLinksQuery, size: Int): Boolean = size !in 1..properties.maxLimit ||
        query.afterLinkIndex < 0 ||
        (query.afterLinkIndex > 0 && query.requestId == null && query.summaryRequestId == null) ||
        (query.beforeCreatedAt == null) != (query.beforeRequestId == null) ||
        (query.phase == MeetingLinkReadPhase.LINKS && query.beforeRequestId != null) ||
        (query.phase == MeetingLinkReadPhase.RELATIONS && query.requestId != null && query.beforeRequestId != null)

    private fun succeededAgenda(callbackBody: String): MeetingAgendaSummaryResult? =
        summaries.summary(callbackBody)?.takeIf { it.status == MeetingRegionStatus.SUCCEEDED }?.agenda

    private inner class CallbackRead(private val sourceNoteId: String, query: AgentMeetingLinksQuery) {
        var phase = if (query.afterLinkIndex > 0) MeetingLinkReadPhase.LINKS else query.phase
            private set
        var requestId = query.requestId
            private set
        var summaryId = query.summaryRequestId
            private set
        var links: MeetingRelationsResult? = null
            private set
        var summary: MeetingAgendaSummaryResult? = null
            private set
        var calls = 0
            private set
        private var beforeTime = query.beforeCreatedAt
        private var beforeId = query.beforeRequestId
        private val started = System.nanoTime()

        fun walkToLinks(): KnowledgeTraversalStop? {
            while (phase != MeetingLinkReadPhase.LINKS) {
                stopReason()?.let { return it }
                if (phase == MeetingLinkReadPhase.RELATIONS) readRelations() else readSummary()
            }
            beforeTime = null
            beforeId = null
            return null
        }

        fun loadPinnedResults(): KnowledgeTraversalStop? {
            val pinnedLinks = requestId?.takeIf { links == null }
            val pinnedSummary = summaryId?.takeIf { summary == null }
            if (pinnedLinks == null && pinnedSummary == null) return null
            stopReason()?.let { return it }
            val selected = meetings.selectedCallbacks(sourceNoteId, requestId, summaryId).associateBy { it.requestId }
            calls++
            if (pinnedLinks != null) {
                links = selected[pinnedLinks]?.let { reader.relations(it.body) }
                    ?: throw AgentQueryItemNotFoundException()
            }
            if (pinnedSummary != null) {
                summary = selected[pinnedSummary]?.let { succeededAgenda(it.body) }
                    ?: throw AgentQueryItemNotFoundException()
            }
            return null
        }

        fun partial(source: EndedMeetingHeader, afterLinkIndex: Int, stop: KnowledgeTraversalStop) = AgentMeetingLinks(
            sourceNoteId = sourceNoteId,
            requestId = requestId,
            notes = listOf(source),
            meetingLinks = emptyList(),
            agendaLinks = emptyList(),
            nextLinkIndex = afterLinkIndex.takeIf { phase == MeetingLinkReadPhase.LINKS },
            nextBeforeCreatedAt = beforeTime,
            nextBeforeRequestId = beforeId,
            inspectedLinks = 0,
            callbackQueries = calls,
            hasMore = true,
            stopReason = stop,
            summaryRequestId = summaryId,
            phase = phase,
        )

        private fun readRelations() {
            val callback = nextCallback(requestId, MeetingAnalysisRegion.RELATIONS)
            val parsed = callback?.let { reader.relations(it.body) }
            if (!accepts(requestId, callback, parsed)) return
            links = parsed
            requestId = callback?.requestId
            phase = MeetingLinkReadPhase.SUMMARY
        }

        private fun readSummary() {
            val callback = nextCallback(summaryId, MeetingAnalysisRegion.SUMMARY)
            val parsed = callback?.let { succeededAgenda(it.body) }
            if (!accepts(summaryId, callback, parsed)) return
            summary = parsed
            summaryId = callback?.requestId
            phase = MeetingLinkReadPhase.LINKS
        }

        private fun nextCallback(pinned: String?, region: MeetingAnalysisRegion): RelationsCallbackSelection? =
            meetings.relationCallback(sourceNoteId, pinned, beforeTime, beforeId, region).also { calls++ }

        private fun accepts(pinned: String?, callback: RelationsCallbackSelection?, parsed: Any?): Boolean {
            if (parsed == null && pinned != null) throw AgentQueryItemNotFoundException()
            if (parsed == null && callback != null) {
                beforeTime = callback.createdAt
                beforeId = callback.requestId
                return false
            }
            beforeTime = null
            beforeId = null
            return true
        }

        private fun stopReason(): KnowledgeTraversalStop? = when {
            calls >= properties.maxRelationQueries -> KnowledgeTraversalStop.QUERY_LIMIT

            calls > 0 && (System.nanoTime() - started) / 1_000_000 >= properties.maxTraversalMillis ->
                KnowledgeTraversalStop.TIME_LIMIT

            else -> null
        }
    }

    private class LinkWindow(
        meetingList: List<MeetingRelationsResult.MeetingLink>,
        agendaList: List<MeetingRelationsResult.AgendaLink>,
        conflictList: List<MeetingRelationsResult.MeetingLink>,
        private val afterLinkIndex: Int,
        scan: Int,
    ) {
        val total = meetingList.size.toLong() + agendaList.size + conflictList.size
        val end = minOf(total, afterLinkIndex.toLong() + scan).toInt()
        val meetings = slice(meetingList, 0)
        val agendas = slice(agendaList, meetingList.size)
        val conflicts = slice(conflictList, meetingList.size + agendaList.size)
        val relations = meetings + conflicts

        private fun <T> slice(values: List<T>, offset: Int) = values.withIndex().asSequence()
            .drop(maxOf(0, afterLinkIndex - offset)).take(maxOf(0, end - maxOf(afterLinkIndex, offset)))
            .map { IndexedValue(it.index + offset, it.value) }.toList()
    }

    private fun select(
        projectId: String,
        source: EndedMeetingHeader,
        noteIds: Set<String>?,
        read: CallbackRead,
        query: AgentMeetingLinksQuery,
        size: Int,
    ): AgentMeetingLinks {
        val sourceId = source.noteId
        val requestId = read.requestId
        val agendaSource = agendaSourceOf(read)
        val scan = minOf(properties.maxCandidates, properties.maxNodes / 2)
        val window = LinkWindow(
            read.links?.meetingLinks.orEmpty(),
            agendaSource.links,
            read.links?.conflicts.orEmpty(),
            query.afterLinkIndex,
            scan,
        )
        if (query.afterLinkIndex.toLong() > window.total) throw AgentQueryInvalidException()
        val selectedIds =
            setOf(sourceId) + window.relations.mapNotNull { it.value.targetNoteId } +
                window.agendas.map { it.value.targetNoteId }
        val headers = meetings.headers(projectId, noteIds, null, null, selectedIds.size, selectedIds)
        val allowed = headers.map { it.noteId }.toSet()
        val resolveMeetingLink =
            meetingLinkResolver(projectId, noteIds, sourceId, requestId.orEmpty(), headers, allowed, window.relations)
        val meetingResults = window.meetings.mapNotNull { (index, link) ->
            resolveMeetingLink(link)?.let { AgentMeetingLinks.MeetingLink(index, it) }
        }
        val conflictResults = window.conflicts.mapNotNull { (index, link) ->
            resolveMeetingLink(link)?.let { AgentMeetingLinks.MeetingLink(index, it) }
        }
        val agendaResults = agendaLinksOf(sourceId, agendaSource, headers, allowed, window.agendas)

        val positions = (
            meetingResults.map { it.index } + agendaResults.map { it.index } +
                conflictResults.map { it.index }
            ).sorted()
        val next = if (positions.size > size) positions[size - 1] + 1 else window.end
        val kept = positions.take(size).toSet()
        val selectedMeetings = meetingResults.filter { it.index in kept }
        val selectedConflicts = conflictResults.filter { it.index in kept }
        val selectedAgendaLinks = agendaResults.filter { it.index in kept }
        val returnedNotes =
            setOf(sourceId) +
                (selectedMeetings + selectedConflicts).flatMap {
                    listOfNotNull(it.link.source.noteId, it.link.target.noteId)
                } +
                selectedAgendaLinks.flatMap { listOf(it.link.source.noteId, it.link.target.noteId) }
        val hasMore = next.toLong() < window.total
        return AgentMeetingLinks(
            sourceNoteId = sourceId,
            requestId = requestId,
            notes = headers.filter { it.noteId in returnedNotes },
            meetingLinks = selectedMeetings,
            agendaLinks = selectedAgendaLinks,
            nextLinkIndex = next.takeIf { hasMore },
            nextBeforeCreatedAt = null,
            nextBeforeRequestId = null,
            inspectedLinks = window.end - query.afterLinkIndex,
            callbackQueries = read.calls,
            hasMore = hasMore,
            stopReason = when {
                !hasMore -> KnowledgeTraversalStop.EXHAUSTED
                scan == 0 -> KnowledgeTraversalStop.NODE_LIMIT
                else -> KnowledgeTraversalStop.LIMIT
            },
            summaryRequestId = read.summaryId,
            phase = MeetingLinkReadPhase.LINKS,
            conflicts = selectedConflicts,
        )
    }

    private fun agendaSourceOf(read: CallbackRead): ReadMeetingAgendaLinksHandler.Source {
        val summary = read.summary
        return if (summary?.agendaLinks != null) {
            ReadMeetingAgendaLinksHandler.Source(
                checkNotNull(read.summaryId),
                checkNotNull(summary.agendaLinks),
                summary,
            )
        } else {
            ReadMeetingAgendaLinksHandler.Source(read.requestId.orEmpty(), read.links?.agendaLinks.orEmpty())
        }
    }

    private fun meetingLinkResolver(
        projectId: String,
        noteIds: Set<String>?,
        sourceId: String,
        requestId: String,
        headers: List<EndedMeetingHeader>,
        allowed: Set<String>,
        relations: List<IndexedValue<MeetingRelationsResult.MeetingLink>>,
    ): (MeetingRelationsResult.MeetingLink) -> ProjectMeetingLinks.MeetingLink? {
        val refs = mutableMapOf<String, MutableList<MeetingAnalysisReference>>()
        relations.forEach { (_, link) ->
            refs.getOrPut(sourceId) { mutableListOf() }.add(link.source)
            val targetNoteId = link.targetNoteId
            if (targetNoteId in allowed) {
                link.target?.let { refs.getOrPut(checkNotNull(targetNoteId)) { mutableListOf() }.add(it) }
            }
        }
        val heads = refs.mapValues { (noteId, values) ->
            val ids = values.map { it.proposalId }.toSet()
            proposals.page(noteId, true, null, null, null, ids.size, proposalIds = ids)
        }
        val revisions = meetings.findProposalRevisions(allowed, refs.values.flatten())
        val approvedRefs = relations.mapNotNull { it.value.approvedTarget }.toSet()
        val permittedIds = knowledge.existingItemIds(projectId, approvedRefs.map { it.itemId }, noteIds)
        val approved = targets.find(projectId, approvedRefs.filter { it.itemId in permittedIds })
        return { link ->
            ProjectMeetingLinkAssembly.connections(
                headers,
                heads,
                listOf(
                    ProjectMeetingLinkAssembly.Source(
                        sourceId,
                        requestId,
                        MeetingRelationsResult(
                            contexts = emptyList(),
                            relations = emptyList(),
                            meetingLinks = listOf(link),
                        ),
                    ),
                ),
                approved,
                revisions,
            ).meetingLinks.singleOrNull()
        }
    }

    private fun agendaLinksOf(
        sourceId: String,
        agendaSource: ReadMeetingAgendaLinksHandler.Source,
        headers: List<EndedMeetingHeader>,
        allowed: Set<String>,
        links: List<IndexedValue<MeetingRelationsResult.AgendaLink>>,
    ): List<AgentMeetingLinks.AgendaLink> {
        val agendaIds = mutableMapOf<String, MutableSet<String>>()
        val origins = mutableSetOf<Agenda.Origin>()
        fun wanted(noteId: String, id: String?, ref: String?) {
            if (noteId !in allowed) return
            id?.let { agendaIds.getOrPut(noteId) { mutableSetOf() }.add(it) }
            if (noteId == sourceId && ref != null) {
                val mapped = agendaSource.summary?.sections?.firstOrNull { it.ref == ref }?.agendaId
                mapped?.let { agendaIds.getOrPut(noteId) { mutableSetOf() }.add(it) }
                origins.add(Agenda.Origin(agendaSource.requestId, ref))
            }
        }
        links.forEach { (_, link) ->
            wanted(sourceId, link.sourceAgendaId, link.sourceRef)
            wanted(link.targetNoteId, link.targetAgendaId, link.targetRef)
        }
        val selectedAgendas = (agendaIds.keys + sourceId).associateWith {
            agendas.references(it, agendaIds[it].orEmpty(), if (it == sourceId) origins else emptySet())
        }
        return links.mapNotNull { (index, link) ->
            agendaLinks.resolveLink(headers, selectedAgendas, sourceId, agendaSource, link)?.let {
                AgentMeetingLinks.AgendaLink(
                    index,
                    ProjectMeetingLinks.AgendaLink(
                        ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                        ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
                    ),
                )
            }
        }
    }
}

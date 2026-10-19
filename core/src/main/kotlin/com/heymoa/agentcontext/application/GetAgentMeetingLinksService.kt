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
import com.heymoa.analysis.application.dto.MeetingRelationsResult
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
        if (size !in 1..properties.maxLimit || query.afterLinkIndex < 0 ||
            (query.afterLinkIndex > 0 && query.requestId == null && query.summaryRequestId == null) ||
            (query.beforeCreatedAt == null) != (query.beforeRequestId == null) ||
            (query.phase == MeetingLinkReadPhase.LINKS && query.beforeRequestId != null) ||
            (query.phase == MeetingLinkReadPhase.RELATIONS && query.requestId != null && query.beforeRequestId != null)
        ) {
            throw AgentQueryInvalidException()
        }
        val source = meetings.headers(projectId, noteIds, null, null, 1, setOf(sourceNoteId)).singleOrNull()
            ?: throw AgentQueryItemNotFoundException()
        var phase = if (query.afterLinkIndex > 0) MeetingLinkReadPhase.LINKS else query.phase
        var requestId = query.requestId
        var summaryId = query.summaryRequestId
        var beforeTime = query.beforeCreatedAt
        var beforeId = query.beforeRequestId
        var calls = 0
        val started = System.nanoTime()
        var links: MeetingRelationsResult? = null
        var summary: MeetingAgendaSummaryResult? = null
        fun stopped(): KnowledgeTraversalStop? = when {
            calls >= properties.maxRelationQueries -> KnowledgeTraversalStop.QUERY_LIMIT

            calls > 0 && (System.nanoTime() - started) / 1_000_000 >= properties.maxTraversalMillis ->
                KnowledgeTraversalStop.TIME_LIMIT

            else -> null
        }
        fun partial(stop: KnowledgeTraversalStop) = AgentMeetingLinks(
            sourceNoteId, requestId, listOf(source), emptyList(), emptyList(),
            query.afterLinkIndex.takeIf { phase == MeetingLinkReadPhase.LINKS },
            beforeTime, beforeId, 0, calls, true, stop, summaryId, phase,
        )
        while (phase != MeetingLinkReadPhase.LINKS) {
            stopped()?.let { return partial(it) }
            val region = if (phase ==
                MeetingLinkReadPhase.RELATIONS
            ) {
                MeetingAnalysisRegion.RELATIONS
            } else {
                MeetingAnalysisRegion.SUMMARY
            }
            val fixed = if (phase == MeetingLinkReadPhase.RELATIONS) requestId else summaryId
            val callback = meetings.relationCallback(sourceNoteId, fixed, beforeTime, beforeId, region)
            calls++
            if (phase == MeetingLinkReadPhase.RELATIONS) {
                val parsed = callback?.let { reader.relations(it.body) }
                if (parsed != null || callback == null) {
                    if (fixed != null && parsed == null) throw AgentQueryItemNotFoundException()
                    links = parsed
                    requestId = callback?.requestId
                    phase = MeetingLinkReadPhase.SUMMARY
                    beforeTime = null
                    beforeId = null
                    continue
                }
            } else {
                val parsed = callback?.let { summaries.summary(it.body) }
                    ?.takeIf { it.status == MeetingRegionStatus.SUCCEEDED }?.agenda
                if (parsed != null || callback == null) {
                    if (fixed != null && parsed == null) throw AgentQueryItemNotFoundException()
                    summary = parsed
                    summaryId = callback?.requestId
                    phase = MeetingLinkReadPhase.LINKS
                    break
                }
            }
            if (fixed != null) throw AgentQueryItemNotFoundException()
            beforeTime = callback?.createdAt
            beforeId = callback?.requestId
        }
        beforeTime = null
        beforeId = null
        // 재개에서는 두 원본을 한 질의로 읽어 예산 1에서도 전진합니다. null은 최초 선택 없음입니다.
        if ((requestId != null && links == null) || (summaryId != null && summary == null)) {
            stopped()?.let { return partial(it) }
            val selected = meetings.selectedCallbacks(sourceNoteId, requestId, summaryId).associateBy { it.requestId }
            calls++
            if (requestId != null && links == null) {
                links = selected[requestId]?.let { reader.relations(it.body) }
                    ?: throw AgentQueryItemNotFoundException()
            }
            if (summaryId != null && summary == null) {
                summary = selected[summaryId]?.let { summaries.summary(it.body) }
                    ?.takeIf { it.status == MeetingRegionStatus.SUCCEEDED }?.agenda
                    ?: throw AgentQueryItemNotFoundException()
            }
        }
        return select(projectId, source, noteIds, requestId, summaryId, links, summary, query, size, calls)
    }

    private fun select(
        projectId: String,
        source: EndedMeetingHeader,
        noteIds: Set<String>?,
        requestId: String?,
        summaryId: String?,
        links: MeetingRelationsResult?,
        summary: MeetingAgendaSummaryResult?,
        query: AgentMeetingLinksQuery,
        size: Int,
        calls: Int,
    ): AgentMeetingLinks {
        val sourceId = source.noteId
        val meetingsList = links?.meetingLinks.orEmpty()
        val conflicts = links?.conflicts.orEmpty()
        val agendaSource = if (summary?.agendaLinks != null) {
            ReadMeetingAgendaLinksHandler.Source(checkNotNull(summaryId), checkNotNull(summary.agendaLinks), summary)
        } else {
            ReadMeetingAgendaLinksHandler.Source(requestId.orEmpty(), links?.agendaLinks.orEmpty())
        }
        val total = meetingsList.size.toLong() + agendaSource.links.size + conflicts.size
        if (query.afterLinkIndex.toLong() > total) throw AgentQueryInvalidException()
        val scan = minOf(properties.maxCandidates, properties.maxNodes / 2)
        val end = minOf(total, query.afterLinkIndex.toLong() + scan).toInt()
        fun <T> slice(values: List<T>, offset: Int) = values.withIndex().asSequence()
            .drop(maxOf(0, query.afterLinkIndex - offset)).take(maxOf(0, end - maxOf(query.afterLinkIndex, offset)))
            .map { IndexedValue(it.index + offset, it.value) }.toList()
        val meetingSlice = slice(meetingsList, 0)
        val agendaSlice = slice(agendaSource.links, meetingsList.size)
        val conflictSlice = slice(conflicts, meetingsList.size + agendaSource.links.size)
        val relationSlice = meetingSlice + conflictSlice
        val selectedIds =
            setOf(sourceId) + relationSlice.mapNotNull { it.value.targetNoteId } +
                agendaSlice.map { it.value.targetNoteId }
        val headers = meetings.headers(projectId, noteIds, null, null, selectedIds.size, selectedIds)
        val allowed = headers.map { it.noteId }.toSet()
        val refs = mutableMapOf<String, MutableList<com.heymoa.analysis.application.dto.MeetingAnalysisReference>>()
        relationSlice.forEach { (_, link) ->
            refs.getOrPut(sourceId) { mutableListOf() }.add(link.source)
            val targetNoteId = link.targetNoteId
            if (targetNoteId in
                allowed
            ) {
                link.target?.let { refs.getOrPut(checkNotNull(targetNoteId)) { mutableListOf() }.add(it) }
            }
        }
        val heads = refs.mapValues { (noteId, values) ->
            val ids = values.map { it.proposalId }.toSet()
            proposals.page(noteId, true, null, null, null, ids.size, proposalIds = ids)
        }
        val revisions = meetings.findProposalRevisions(allowed, refs.values.flatten())
        val approvedRefs = relationSlice.mapNotNull { it.value.approvedTarget }.toSet()
        val permittedIds = knowledge.existingItemIds(projectId, approvedRefs.map { it.itemId }, noteIds)
        val approved = targets.find(projectId, approvedRefs.filter { it.itemId in permittedIds })
        fun relation(link: MeetingRelationsResult.MeetingLink): ProjectMeetingLinks.MeetingLink? {
            val result = ProjectMeetingLinkAssembly.connections(
                headers,
                heads,
                listOf(
                    ProjectMeetingLinkAssembly.Source(
                        sourceId,
                        requestId.orEmpty(),
                        MeetingRelationsResult(
                            contexts = emptyList(),
                            relations = emptyList(),
                            meetingLinks = listOf(link),
                        ),
                    ),
                ),
                approved,
                revisions,
            )
            return result.meetingLinks.singleOrNull()
        }
        val meetingResults = meetingSlice.mapNotNull { (index, link) ->
            relation(link)?.let { AgentMeetingLinks.MeetingLink(index, it) }
        }
        val conflictResults = conflictSlice.mapNotNull { (index, link) ->
            relation(link)?.let { AgentMeetingLinks.MeetingLink(index, it) }
        }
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
        agendaSlice.forEach { (_, link) ->
            wanted(sourceId, link.sourceAgendaId, link.sourceRef)
            wanted(link.targetNoteId, link.targetAgendaId, link.targetRef)
        }
        val selectedAgendas = (agendaIds.keys + sourceId).associateWith {
            agendas.references(it, agendaIds[it].orEmpty(), if (it == sourceId) origins else emptySet())
        }
        val agendaResults = agendaSlice.mapNotNull { (index, link) ->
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
        val positions = (
            meetingResults.map { it.index } + agendaResults.map { it.index } +
                conflictResults.map { it.index }
            ).sorted()
        val next = if (positions.size > size) positions[size - 1] + 1 else end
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
        return AgentMeetingLinks(
            sourceId, requestId, headers.filter { it.noteId in returnedNotes }, selectedMeetings, selectedAgendaLinks,
            next.takeIf { it.toLong() < total }, null, null, end - query.afterLinkIndex, calls, next.toLong() < total,
            when {
                next.toLong() >= total -> KnowledgeTraversalStop.EXHAUSTED
                scan == 0 -> KnowledgeTraversalStop.NODE_LIMIT
                else -> KnowledgeTraversalStop.LIMIT
            },
            summaryId, MeetingLinkReadPhase.LINKS, selectedConflicts,
        )
    }
}

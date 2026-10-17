package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentMeetingLinks
import com.heymoa.agentcontext.application.dto.AgentMeetingLinksQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.ProjectMeetingLinkAssembly
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.proposal.application.ProposalQueryDao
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
            (query.afterLinkIndex > 0 && query.requestId == null) ||
            (query.beforeCreatedAt == null) != (query.beforeRequestId == null) ||
            (query.requestId != null && query.beforeRequestId != null)
        ) {
            throw AgentQueryInvalidException()
        }
        val source = meetings.headers(projectId, noteIds, null, null, 1, setOf(sourceNoteId)).singleOrNull()
            ?: throw AgentQueryItemNotFoundException()
        var beforeTime = query.beforeCreatedAt
        var beforeId = query.beforeRequestId
        val started = System.nanoTime()
        repeat(properties.maxRelationQueries) { attempt ->
            if (attempt > 0 && (System.nanoTime() - started) / 1_000_000 >= properties.maxTraversalMillis) {
                return AgentMeetingLinks(
                    sourceNoteId, null, listOf(source), emptyList(), emptyList(), null,
                    beforeTime, beforeId, 0, attempt, true, KnowledgeTraversalStop.TIME_LIMIT,
                )
            }
            val callback = meetings.relationCallback(sourceNoteId, query.requestId, beforeTime, beforeId)
            if (callback == null) {
                if (query.requestId != null) throw AgentQueryItemNotFoundException()
                return AgentMeetingLinks(
                    sourceNoteId, null,
                    listOf(
                        source,
                    ),
                    emptyList(), emptyList(), null, null, null, 0, attempt + 1, false, KnowledgeTraversalStop.EXHAUSTED,
                )
            }
            val links = reader.relations(callback.body)
            if (links != null) {
                return select(projectId, sourceNoteId, noteIds, callback.requestId, links, query, size, attempt + 1)
            }
            if (query.requestId != null) throw AgentQueryItemNotFoundException()
            beforeTime = callback.createdAt
            beforeId = callback.requestId
        }
        return AgentMeetingLinks(
            sourceNoteId, null, listOf(source), emptyList(), emptyList(), null,
            beforeTime, beforeId, 0, properties.maxRelationQueries, true, KnowledgeTraversalStop.QUERY_LIMIT,
        )
    }

    private fun select(
        projectId: String,
        sourceNoteId: String,
        noteIds: Set<String>?,
        requestId: String,
        links: MeetingRelationsResult,
        query: AgentMeetingLinksQuery,
        size: Int,
        callbackQueries: Int,
    ): AgentMeetingLinks {
        val total = links.meetingLinks.size.toLong() + links.agendaLinks.size
        if (query.afterLinkIndex.toLong() > total) throw AgentQueryInvalidException()
        val scanSize = minOf(properties.maxCandidates, properties.maxNodes / 2)
        val end = minOf(total, query.afterLinkIndex.toLong() + scanSize).toInt()
        val meetingSlice = links.meetingLinks.withIndex().asSequence()
            .drop(query.afterLinkIndex).take(end - query.afterLinkIndex).toList()
        val agendaStart = maxOf(0, query.afterLinkIndex - links.meetingLinks.size)
        val agendaEnd = maxOf(0, end - links.meetingLinks.size)
        val agendaSlice = links.agendaLinks.withIndex().asSequence().drop(
            agendaStart,
        ).take(agendaEnd - agendaStart).toList()
        val selectedNoteIds = setOf(sourceNoteId) + meetingSlice.map { it.value.targetNoteId } +
            agendaSlice.map { it.value.targetNoteId }
        val headers = meetings.headers(projectId, noteIds, null, null, selectedNoteIds.size, selectedNoteIds)
        val allowed = headers.map { it.noteId }.toSet()
        val proposalIds = mutableMapOf<String, MutableSet<String>>()
        val agendaIds = mutableMapOf<String, MutableSet<String>>()
        val origins = mutableSetOf<Agenda.Origin>()
        meetingSlice.forEach { (_, link) ->
            if (link.targetNoteId in allowed) {
                proposalIds.getOrPut(sourceNoteId) { mutableSetOf() }.add(link.source.proposalId)
                proposalIds.getOrPut(link.targetNoteId) { mutableSetOf() }.add(link.target.proposalId)
            }
        }
        agendaSlice.forEach { (_, link) ->
            if (link.targetNoteId in allowed) {
                link.sourceAgendaId?.let { agendaIds.getOrPut(sourceNoteId) { mutableSetOf() }.add(it) }
                link.sourceRef?.let { origins.add(Agenda.Origin(requestId, it)) }
                agendaIds.getOrPut(link.targetNoteId) { mutableSetOf() }.add(link.targetAgendaId)
            }
        }
        val heads = proposalIds.mapValues { (noteId, ids) ->
            proposals.page(noteId, true, null, null, null, ids.size, proposalIds = ids)
        }
        val selectedAgendas = (agendaIds.keys + sourceNoteId).associateWith { noteId ->
            agendas.references(noteId, agendaIds[noteId].orEmpty(), if (noteId == sourceNoteId) origins else emptySet())
        }
        val ordered = headers.map { it.noteId }
        val meetingResults = meetingSlice.mapNotNull { (index, link) ->
            val result = ProjectMeetingLinkAssembly.connections(
                ordered,
                heads,
                selectedAgendas,
                listOf(
                    ProjectMeetingLinkAssembly.Source(
                        sourceNoteId,
                        requestId,
                        links.copy(meetingLinks = listOf(link), agendaLinks = emptyList()),
                    ),
                ),
            ).meetingLinks.singleOrNull()
            result?.let { AgentMeetingLinks.MeetingLink(index, it) }
        }
        val agendaResults = agendaSlice.mapNotNull { (index, link) ->
            val result = ProjectMeetingLinkAssembly.connections(
                ordered,
                heads,
                selectedAgendas,
                listOf(
                    ProjectMeetingLinkAssembly.Source(
                        sourceNoteId,
                        requestId,
                        links.copy(meetingLinks = emptyList(), agendaLinks = listOf(link)),
                    ),
                ),
            ).agendaLinks.singleOrNull()
            result?.let { AgentMeetingLinks.AgendaLink(index + links.meetingLinks.size, it) }
        }
        val positions = (meetingResults.map { it.index } + agendaResults.map { it.index }).sorted()
        val next = if (positions.size > size) positions[size - 1] + 1 else end
        val kept = positions.take(size).toSet()
        val selectedMeetings = meetingResults.filter { it.index in kept }
        val selectedAgendaLinks = agendaResults.filter { it.index in kept }
        val returnedNotes = setOf(sourceNoteId) +
            selectedMeetings.flatMap { listOf(it.link.source.noteId, it.link.target.noteId) } +
            selectedAgendaLinks.flatMap { listOf(it.link.source.noteId, it.link.target.noteId) }
        return AgentMeetingLinks(
            sourceNoteId, requestId,
            headers.filter {
                it.noteId in returnedNotes
            },
            selectedMeetings, selectedAgendaLinks,
            next.takeIf { it.toLong() < total }, null, null, end - query.afterLinkIndex, callbackQueries,
            next.toLong() < total,
            when {
                next.toLong() >= total -> KnowledgeTraversalStop.EXHAUSTED
                scanSize == 0 -> KnowledgeTraversalStop.NODE_LIMIT
                else -> KnowledgeTraversalStop.LIMIT
            },
        )
    }
}

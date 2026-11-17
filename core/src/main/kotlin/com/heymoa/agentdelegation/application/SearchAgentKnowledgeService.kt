package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgendaSearchHit
import com.heymoa.agentdelegation.application.dto.AgentAgendaSearchItem
import com.heymoa.agentdelegation.application.dto.AgentKnowledgeSearchItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordSearchItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingReviewState
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import com.heymoa.agentdelegation.application.dto.AgentProposalEvidence
import com.heymoa.agentdelegation.application.dto.AgentProposalSearchItem
import com.heymoa.agentdelegation.application.dto.AgentSearchHits
import com.heymoa.agentdelegation.application.dto.AgentSearchQuery
import com.heymoa.agentdelegation.application.dto.AgentSearchResult
import com.heymoa.agentdelegation.application.dto.AgentSearchTarget
import com.heymoa.agentdelegation.application.dto.AgentTranscriptSearchItem
import com.heymoa.agentdelegation.application.dto.KnowledgeSearchHit
import com.heymoa.agentdelegation.application.dto.MeetingRecordSearchHit
import com.heymoa.agentdelegation.application.dto.ProposalSearchHit
import com.heymoa.agentdelegation.application.dto.TranscriptSearchHit
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectQueryDao
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.MDC
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

@Service
class SearchAgentKnowledgeService(
    private val access: WorkspaceAccessHandler,
    private val scope: AgentMeetingScopeHandler,
    private val meetings: AgentMeetingQueryDao,
    private val projects: ProjectQueryDao,
    private val search: AgentSearchPort,
    private val transcripts: TranscriptQueryDao,
    private val proposals: ProposalQueryDao,
    private val agendas: AgendaQueryDao,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val reviews: AgentMeetingReviewReader,
    private val records: AgentMeetingRecordHandler,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    operator fun invoke(userId: String, workspaceId: String, query: AgentSearchQuery): AgentSearchResult {
        val range = requireNotNull(readOnly.execute { scopeOf(userId, workspaceId, query) })
        val found = ask(query, range)
        return requireNotNull(readOnly.execute { reread(query, range, found) })
    }

    private fun scopeOf(userId: String, workspaceId: String, query: AgentSearchQuery): Range {
        val meetingIds = query.meetingIds
        if (meetingIds != null) {
            val notes = meetingIds.distinct().map { meetingId ->
                val note = scope.requireNoteWithProject(userId, workspaceId, meetingId).note
                if (query.projectId != null && note.projectId != query.projectId) throw NoteNotFoundException()
                AgentNoteScope(meetingId, note.projectId, note.title)
            }
            return Range(notes, notes.map { it.projectId }.distinct())
        }
        if (query.projectId != null) {
            scope.requireProject(userId, workspaceId, query.projectId)
            return Range(meetings.findNoteScope(workspaceId, query.projectId), listOf(query.projectId))
        }
        access.requireMember(workspaceId, userId)
        return Range(
            meetings.findNoteScope(workspaceId, null),
            projects.findAllByWorkspaceId(workspaceId).map {
                it.projectId
            },
        )
    }

    private fun ask(query: AgentSearchQuery, range: Range): Found {
        val noteIds = range.notes.map { it.noteId }
        val text = query.query
        val limit = query.limit
        val calls = buildMap<AgentSearchTarget, () -> AgentSearchHits<*>> {
            fun target(target: AgentSearchTarget, ids: List<String>, call: () -> AgentSearchHits<*>) {
                if (target !in query.targets) return
                put(target, if (ids.isEmpty()) ({ AgentSearchHits.Found(emptyList<Nothing>()) }) else call)
            }
            target(AgentSearchTarget.TRANSCRIPT, noteIds) { search.transcripts(text, noteIds, limit) }
            target(AgentSearchTarget.PROPOSAL, noteIds) { search.proposals(text, noteIds, limit) }
            target(AgentSearchTarget.AGENDA, noteIds) { search.agendas(text, noteIds, limit) }
            target(AgentSearchTarget.KNOWLEDGE, range.projectIds) { search.knowledge(text, range.projectIds, limit) }
            target(AgentSearchTarget.MEETING_RECORD, noteIds) { search.meetingRecords(text, noteIds, limit) }
        }
        val context = MDC.getCopyOfContextMap()
        val results = Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            calls.mapValues { (_, call) ->
                executor.submit(
                    Callable {
                        context?.let(MDC::setContextMap)
                        try {
                            call()
                        } finally {
                            MDC.clear()
                        }
                    },
                )
            }.mapValues { (_, future) ->
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        }
        return Found(results)
    }

    private fun reread(query: AgentSearchQuery, range: Range, found: Found): AgentSearchResult {
        val inScope = range.notes.associateBy { it.noteId }
        val hits = found.of<TranscriptSearchHit>(AgentSearchTarget.TRANSCRIPT)?.map {
            it.filter { hit ->
                hit.noteId in
                    inScope
            }
        }
        val transcriptItems = hits?.map(::transcripts)
        val proposalItems = found.of<ProposalSearchHit>(AgentSearchTarget.PROPOSAL)
            ?.map { proposals(it.filter { hit -> hit.noteId in inScope }) }
        val agendaItems = found.of<AgendaSearchHit>(AgentSearchTarget.AGENDA)
            ?.map { agendas(it.filter { hit -> hit.noteId in inScope }) }
        val projectIds = range.projectIds.toSet()
        val knowledgeItems = found.of<KnowledgeSearchHit>(AgentSearchTarget.KNOWLEDGE)
            ?.map { knowledge(it.filter { hit -> hit.projectId in projectIds }) }
        val recordItems = found.of<MeetingRecordSearchHit>(AgentSearchTarget.MEETING_RECORD)
            ?.map { records(it.filter { hit -> hit.noteId in inScope }) }

        val meetingIds = buildSet {
            transcriptItems.items().forEach { add(it.meetingId) }
            proposalItems.items().forEach { add(it.meetingId) }
            agendaItems.items().forEach { add(it.meetingId) }
            recordItems.items().forEach { add(it.meetingId) }
        }
        return AgentSearchResult(
            projectId = query.projectId,
            meetingCount = range.notes.size,
            transcripts = transcriptItems,
            proposals = proposalItems,
            agendas = agendaItems,
            knowledge = knowledgeItems,
            meetingRecords = recordItems,
            meetingTitles = meetingIds.associateWith { inScope.getValue(it).title },
        )
    }

    private fun transcripts(hits: List<TranscriptSearchHit>): List<AgentTranscriptSearchItem> = hits.mapNotNull { hit ->
        val chunk = hit.text.trimStart()
        transcripts.findAfter(hit.noteId, hit.startMs, -1, SAME_START_SEGMENTS)
            .takeWhile { it.startedAtMs == hit.startMs }
            .filter { it.text.isNotBlank() && chunk.startsWith(it.text.trim()) }
            .minWithOrNull(compareBy({ it.endedAtMs }, { it.sequence }))
            ?.let { AgentTranscriptSearchItem(hit.noteId, it.segmentId, it.startedAtMs, hit.text) }
    }.distinctBy { it.meetingId to it.segmentId }

    private fun proposals(hits: List<ProposalSearchHit>): List<AgentProposalSearchItem> {
        val alive = hits.groupBy { it.noteId }.flatMap { (noteId, group) ->
            val ids = group.map { it.proposalId }.distinct()
            val heads = proposals.page(noteId, true, null, null, null, ids.size, proposalIds = ids)
                .filter { it.kind != ProposalKind.AGENDA && it.closeReason != ProposalCloseReason.RETRACTED }
            if (heads.isEmpty()) return@flatMap emptyList()
            val review = reviews.read(noteId)
            heads.map { proposal ->
                val proposalId = proposal.key.proposalId
                val recordItemId = review.readableItemIdsOfProposals(listOf(proposalId)).firstOrNull()
                proposalId to AgentProposalSearchItem(proposal, noteId, recordItemId, emptyList())
            }
        }.toMap()
        if (alive.isEmpty()) return emptyList()
        val evidence = proposals.findCitations(alive.keys)
            .filter { alive[it.proposalId]?.proposal?.key?.revision == it.revision }
            .groupBy({ it.proposalId }, { AgentProposalEvidence(it.segmentId, it.startedAtMs) })
        return hits.map { it.proposalId }.distinct().mapNotNull { proposalId ->
            alive[proposalId]?.copy(evidence = evidence[proposalId].orEmpty())
        }
    }

    private fun agendas(hits: List<AgendaSearchHit>): List<AgentAgendaSearchItem> {
        val alive = hits.groupBy { it.noteId }.flatMap { (noteId, group) ->
            val ids = group.map { it.agendaId }.distinct()
            agendas.headers(noteId, null, ids.size, agendaIds = ids).map {
                it.agendaId to AgentAgendaSearchItem(it.agendaId, noteId, it.title, it.completed, it.summary)
            }
        }.toMap()
        return hits.map { it.agendaId }.distinct().mapNotNull { alive[it] }
    }

    private fun knowledge(hits: List<KnowledgeSearchHit>): List<AgentKnowledgeSearchItem> {
        val alive = hits.groupBy { it.projectId }.flatMap { (projectId, group) ->
            knowledge.itemsByIds(projectId, group.map { it.itemId }.distinct(), withEvidence = false)
                .map { it.reference.itemId to AgentKnowledgeSearchItem(projectId, it) }
        }.toMap()
        return hits.map { it.itemId }.distinct().mapNotNull { alive[it] }
    }

    private fun records(hits: List<MeetingRecordSearchHit>): List<AgentMeetingRecordSearchItem> {
        val alive = hits.groupBy { it.noteId }.flatMap { (noteId, group) ->
            val review = reviews.read(noteId)
            if (review.state != AgentMeetingReviewState.APPROVED) return@flatMap emptyList()
            val ids = group.map { it.itemId }.toSet()
            records.assemble(noteId, review, review.recordItems.filter { it.itemId in ids })
                .map { it.item.itemId to AgentMeetingRecordSearchItem(noteId, it) }
        }.toMap()
        return hits.map { it.itemId }.distinct().mapNotNull { alive[it] }
    }

    private fun <T> AgentSearchHits<T>?.items(): List<T> = (this as? AgentSearchHits.Found<T>)?.items.orEmpty()

    private fun <T, R> AgentSearchHits<T>.map(transform: (List<T>) -> List<R>): AgentSearchHits<R> = when (this) {
        is AgentSearchHits.Found -> AgentSearchHits.Found(transform(items))
        AgentSearchHits.Unavailable -> AgentSearchHits.Unavailable
    }

    private companion object {
        const val SAME_START_SEGMENTS = 20L
    }

    private data class Range(val notes: List<AgentNoteScope>, val projectIds: List<String>)

    private class Found(private val results: Map<AgentSearchTarget, AgentSearchHits<*>>) {
        @Suppress("UNCHECKED_CAST")
        fun <T> of(target: AgentSearchTarget): AgentSearchHits<T>? = results[target] as AgentSearchHits<T>?
    }
}

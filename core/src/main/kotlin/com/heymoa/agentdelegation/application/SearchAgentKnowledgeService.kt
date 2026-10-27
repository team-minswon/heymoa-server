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

/**
 * 외부 에이전트의 검색(APP-1463). 위임 범위를 server 가 정해 ai 에 대상마다 병렬로 묻고, 걸린 것을 server 정본에서 다시 읽어
 * 거른다 — ai 색인은 사본이라 지운 노트·뒤집힌 명제·사라진 안건이 늦게 남을 수 있다. 대상끼리 순위를 섞지 않고, 한 대상이
 * 실패하면 그 대상만 [AgentSearchHits.Unavailable] 이다.
 *
 * **ai 호출은 트랜잭션 밖이다.** 범위를 읽고 커넥션을 돌려준 뒤 ai 를 기다리고, 다시 읽기는 새 읽기 트랜잭션 하나에서 한다.
 * 다시 읽기는 걸린 노트·프로젝트마다 한 번이다(대상마다 결과가 `limit` 이하).
 *
 * **범위 밖 흔적이 없다.** 범위 밖 ID 는 ai 에 넘기지 않고, ai 가 범위 밖 ID 를 내도 다시 읽기가 범위 안 ID 만 받는다.
 */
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
                // 프로젝트를 같이 주면 그 프로젝트의 회의여야 한다. 아니면 없는 회의와 같다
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

    /** 고른 대상마다 가상 스레드 하나. 각 호출의 상한은 HTTP 읽기 시간이다. */
    private fun ask(query: AgentSearchQuery, range: Range): Found {
        val noteIds = range.notes.map { it.noteId }
        val text = query.query
        val limit = query.limit
        val calls = buildMap<AgentSearchTarget, () -> AgentSearchHits<*>> {
            // ai 는 빈 범위를 400 으로 거절한다. 범위가 비면 묻지 않고 빈 결과다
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
        // 가상 스레드는 MDC 를 물려받지 않는다. 요청의 requestId·userId 를 ai 호출 로그에 잇는다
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

    /**
     * 조각이 시작하는 발화를 찾는다. ai 는 조각의 시작 시각과 본문만 주고, 같은 시각에 시작하는 발화는 여럿일 수 있다. ai 조각은
     * 발화를 (시작, 끝) 순으로 빈칸으로 이은 것이라 첫 발화의 본문이 조각의 앞머리다 — 그 시각의 발화 가운데 본문이 조각의
     * 앞머리인 것을 ai 와 같은 순서로 고른다. 맞는 것이 없으면(전사가 다시 정리됨) 뺀다. 다른 발화의 ID 를 붙이지 않는다.
     */
    private fun transcripts(hits: List<TranscriptSearchHit>): List<AgentTranscriptSearchItem> = hits.mapNotNull { hit ->
        val chunk = hit.text.trimStart()
        transcripts.findAfter(hit.noteId, hit.startMs, -1, SAME_START_SEGMENTS)
            .takeWhile { it.startedAtMs == hit.startMs }
            .filter { it.text.isNotBlank() && chunk.startsWith(it.text.trim()) }
            .minWithOrNull(compareBy({ it.endedAtMs }, { it.sequence }))
            ?.let { AgentTranscriptSearchItem(hit.noteId, it.segmentId, it.startedAtMs, hit.text) }
    }.distinctBy { it.meetingId to it.segmentId }

    /** 명제의 지금 판. 뒤집힌 명제와 안건 종류는 뺀다 — 안건은 안건 대상이 낸다. */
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
        // 지금 판의 인용만. 지난 판의 인용은 지금 문장의 근거가 아니다
        val evidence = proposals.findCitations(alive.keys)
            .filter { alive[it.proposalId]?.proposal?.key?.revision == it.revision }
            .groupBy({ it.proposalId }, { AgentProposalEvidence(it.segmentId, it.startedAtMs) })
        return hits.map { it.proposalId }.distinct().mapNotNull { proposalId ->
            alive[proposalId]?.copy(evidence = evidence[proposalId].orEmpty())
        }
    }

    /** 안건은 다시 정리되며 ID 가 사라질 수 있다. 아직 있는 것만. */
    private fun agendas(hits: List<AgendaSearchHit>): List<AgentAgendaSearchItem> {
        val alive = hits.groupBy { it.noteId }.flatMap { (noteId, group) ->
            val ids = group.map { it.agendaId }.distinct()
            agendas.headers(noteId, null, ids.size, agendaIds = ids).map {
                it.agendaId to AgentAgendaSearchItem(it.agendaId, noteId, it.title, it.completed, it.summary)
            }
        }.toMap()
        return hits.map { it.agendaId }.distinct().mapNotNull { alive[it] }
    }

    /** 지식 항목의 지금 판. 없으면 뺀다. */
    private fun knowledge(hits: List<KnowledgeSearchHit>): List<AgentKnowledgeSearchItem> {
        val alive = hits.groupBy { it.projectId }.flatMap { (projectId, group) ->
            knowledge.itemsByIds(projectId, group.map { it.itemId }.distinct(), withEvidence = false)
                .map { it.reference.itemId to AgentKnowledgeSearchItem(projectId, it) }
        }.toMap()
        return hits.map { it.itemId }.distinct().mapNotNull { alive[it] }
    }

    /** 승인된 회의의 회의록 포함 항목만. `get_meeting_record` 와 같은 조립이다. */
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
        /** 한 시각에 시작하는 발화를 이만큼까지 본다. 그보다 많으면 뒤의 것은 이을 수 없어 빠진다. */
        const val SAME_START_SEGMENTS = 20L
    }

    private data class Range(val notes: List<AgentNoteScope>, val projectIds: List<String>)

    private class Found(private val results: Map<AgentSearchTarget, AgentSearchHits<*>>) {
        @Suppress("UNCHECKED_CAST")
        fun <T> of(target: AgentSearchTarget): AgentSearchHits<T>? = results[target] as AgentSearchHits<T>?
    }
}

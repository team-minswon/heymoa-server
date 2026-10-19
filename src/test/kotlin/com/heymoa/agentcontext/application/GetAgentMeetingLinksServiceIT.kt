package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentMeetingLinksQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AgentQueryProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class GetAgentMeetingLinksServiceIT(
    private val service: GetAgentMeetingLinksService,
    private val page: GetAgentMeetingPageService,
    private val meetings: EndedMeetingQueryDao,
    private val reader: MeetingRelationsResultReader,
    private val proposals: ProposalQueryDao,
    private val repository: ProposalRepository,
    private val agendas: AgendaRepository,
    private val agendaQueries: AgendaQueryDao,
    private val requests: com.heymoa.analysis.application.MeetingAnalysisRequestRepository,
    private val summaries: com.heymoa.analysis.application.MeetingSummaryReader,
    private val agendaLinks: com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler,
    private val targets: com.heymoa.project.application.ProjectMeetingLinkTargetQueryDao,
    private val knowledge: com.heymoa.project.application.ProjectKnowledgeQueryDao,
    private val entityManager: EntityManager,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `안건 ref가 같은 행을 함께 골라도 기존 안건 순서를 유지한다`() {
        val f = fixtures.memberWithNote()
        val origin = Agenda.Origin("0HZX2K7M9Q4AV", "a1")
        val ordered = tx.execute {
            val original = agendas.replaceAll(
                f.noteId,
                listOf(
                    Agenda(null, f.noteId, "먼저 저장한 안건", false, emptyList(), origin = origin),
                    Agenda(null, f.noteId, "나중에 저장한 안건", false, emptyList(), origin = origin),
                ),
                null,
            )
            agendas.replaceAll(f.noteId, original.reversed(), null)
        }
        val selected = agendaQueries.references(f.noteId, setOf(requireNotNull(ordered.last().id)), setOf(origin))
        assertThat(selected.map { it.agendaId }).containsExactlyElementsOf(ordered.map { requireNotNull(it.id) })
    }

    @Test
    fun `같은 시각의 회의와 callback도 ID를 함께 사용해 빠짐없이 재개한다`() {
        val f = fixtures.memberWithNote()
        val notes = (1..3).map { fixtures.endedNote(f.project, f.userId) }
        val ids = notes.map { requireNotNull(it.id) }
        val time = Instant.parse("2026-07-01T00:00:00Z")
        val callbacks = (1..3).map {
            fixtures.meetingAnalysis(
                notes.first(),
                f.userId,
                schemaVersion = 2,
                relationsResult = """{"projectRelations":[],"taskChanges":[]}""",
            )
        }
        tx.executeWithoutResult {
            entityManager.createQuery("update NoteEntity n set n.meetingStartedAt = :time where n.id in :ids")
                .setParameter("time", time).setParameter("ids", ids).executeUpdate()
            entityManager.createQuery(
                "update MeetingAnalysisRequestEntity r set r.createdAt = :time where r.id in :ids",
            )
                .setParameter("time", time).setParameter("ids", callbacks.map { it.id }).executeUpdate()
        }
        val first = page(f.projectId, null, null, null, 1)
        val second = page(f.projectId, null, first.nextStartedAt, first.nextNoteId, 1)
        val third = page(f.projectId, null, second.nextStartedAt, second.nextNoteId, 1)
        assertThat((first.meetings + second.meetings + third.meetings).map { it.noteId })
            .containsExactlyElementsOf(ids.sortedDescending())
        assertThat(page(f.projectId, null, first.nextStartedAt, first.nextNoteId, 1)).isEqualTo(second)
        val noteId = ids.first()
        val a = requireNotNull(meetings.relationCallback(noteId, null, null, null))
        val b = requireNotNull(meetings.relationCallback(noteId, null, a.createdAt, a.requestId))
        val c = requireNotNull(meetings.relationCallback(noteId, null, b.createdAt, b.requestId))
        assertThat(listOf(a.requestId, b.requestId, c.requestId))
            .containsExactlyElementsOf(callbacks.map { it.id }.sortedDescending())
        assertThat(meetings.relationCallback(noteId, null, a.createdAt, a.requestId)).isEqualTo(b)
        assertThat(meetings.relationCallback(noteId, null, c.createdAt, c.requestId)).isNull()
    }

    @Test
    fun `검사 창의 연결이 모두 탈락해도 빈 부분 페이지 뒤의 유효 연결을 읽는다`() {
        val f = fixtures.memberWithNote()
        val earlier = fixtures.endedNote(f.project, f.userId)
        val later = fixtures.endedNote(f.project, f.userId)
        val earlierId = requireNotNull(earlier.id)
        val laterId = requireNotNull(later.id)
        val target = fixtures.proposals(earlierId, ProposalKind.DECISION to "이전 결정").single()
        val source = fixtures.proposals(laterId, ProposalKind.DECISION to "새 결정").single()
        val ref = """{"proposalId":"${source.proposalId}","revision":1}"""
        val callback = fixtures.meetingAnalysis(
            later,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{
                "projectRelations":[],"taskChanges":[],"agendaLinks":[],"meetingLinks":[
                {"source":$ref,"target":{"noteId":"$laterId","proposalId":"${source.proposalId}","revision":1},
                "kind":"SUPERSEDES","evidenceSequences":[],"reason":"자기 회의라 제외"},
                {"source":$ref,"target":{"noteId":"$earlierId","proposalId":"${target.proposalId}","revision":1},
                "kind":"SUPERSEDES","evidenceSequences":[],"reason":"유효한 앞선 회의"}]}
            """,
        )
        val limited = GetAgentMeetingLinksService(
            meetings,
            reader,
            proposals,
            agendaQueries,
            AgentQueryProperties(maxCandidates = 1), summaries, agendaLinks, targets, knowledge,
        )
        val first = tx.execute { limited(f.projectId, laterId, null, AgentMeetingLinksQuery()) }
        assertThat(first.meetingLinks).isEmpty()
        assertThat(first.hasMore).isTrue()
        assertThat(first.stopReason).isEqualTo(KnowledgeTraversalStop.LIMIT)
        assertThat(first.nextLinkIndex).isEqualTo(1)
        val next = tx.execute {
            limited(f.projectId, laterId, null, AgentMeetingLinksQuery(requestId = callback.id, afterLinkIndex = 1))
        }
        assertThat(next.meetingLinks.single().link.target.noteId).isEqualTo(earlierId)
        assertThat(next.hasMore).isFalse()
        assertThat(next.stopReason).isEqualTo(KnowledgeTraversalStop.EXHAUSTED)
    }

    @Test
    fun `성공 callback의 연결을 페이지로 읽고 실패 재분석은 건너뛰며 성공한 빈 결과로 교체한다`() {
        val f = fixtures.memberWithNote()
        val earlier = fixtures.endedNote(f.project, f.userId)
        val later = fixtures.endedNote(f.project, f.userId)
        val earlierId = requireNotNull(earlier.id)
        val laterId = requireNotNull(later.id)
        val target = fixtures.proposals(earlierId, ProposalKind.DECISION to "기존 결정").single()
        val source = fixtures.proposals(laterId, ProposalKind.DECISION to "변경 결정").single()
        val targetAgenda = tx.execute {
            agendas.replaceAll(
                earlierId,
                listOf(
                    Agenda(
                        null,
                        earlierId,
                        "이전 주제",
                        false,
                        listOf(target.proposalId),
                    ),
                ),
                1,
            )
        }.single()
        val raw = """{"source":{"proposalId":"${source.proposalId}" ,
            "revision":1} ,
            "target":{"noteId":"$earlierId" ,
            "proposalId":"${target.proposalId}" ,
            "revision":1} ,
            "kind":"SUPERSEDES" ,
            "evidenceSequences":[1] ,
            "reason":"변경"}"""
        val callback = fixtures.meetingAnalysis(
            later,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[] ,
            "taskChanges":[] ,
            "meetingLinks":[$raw,$raw] ,
            "agendaLinks":[{"source":{"ref":"a1"} ,
            "target":{"noteId":"$earlierId" ,
            "agendaId":"${targetAgenda.id}"}}]}""",
        )
        val sourceAgenda = tx.execute {
            agendas.replaceAll(
                laterId,
                listOf(
                    Agenda(
                        null,
                        laterId,
                        "새 주제",
                        false,
                        listOf(source.proposalId),
                        origin = Agenda.Origin(callback.id, "a1"),
                    ),
                ),
                1,
            )
        }.single()
        val tinyBudget =
            GetAgentMeetingLinksService(
                meetings, reader, proposals, agendaQueries,
                AgentQueryProperties(
                    maxNodes = 1,
                ),
                summaries, agendaLinks, targets, knowledge,
            )
        val partial = tx.execute { tinyBudget(f.projectId, laterId, null, AgentMeetingLinksQuery()) }
        assertThat(partial.stopReason).isEqualTo(KnowledgeTraversalStop.NODE_LIMIT)
        assertThat(partial.nextLinkIndex).isZero()
        assertThat(partial.meetingLinks).isEmpty()
        fixtures.meetingAnalysis(later, f.userId, relations = MeetingRegionStatus.FAILED)
        val first = service(f.projectId, laterId, null, AgentMeetingLinksQuery(limit = 1))
        assertThat(first.requestId).isEqualTo(callback.id)
        assertThat(first.callbackQueries).isEqualTo(3)
        assertThat(first.meetingLinks.single().link.target.content).isEqualTo("기존 결정")
        assertThat(first.nextLinkIndex).isEqualTo(1)
        assertThat(first.stopReason).isEqualTo(KnowledgeTraversalStop.LIMIT)
        val query = AgentMeetingLinksQuery(requestId = callback.id, afterLinkIndex = 1, limit = 2)
        val next = service(f.projectId, laterId, null, query)
        assertThat(next.meetingLinks.single().index).isEqualTo(1)
        assertThat(next.agendaLinks.single().link.source.agendaId).isEqualTo(sourceAgenda.id)
        assertThat(next.hasMore).isFalse()
        assertThat(service(f.projectId, laterId, null, query)).isEqualTo(next)
        fixtures.meetingAnalysis(
            later,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[],"meetingLinks":[],"agendaLinks":[]}""",
        )
        val empty = service(f.projectId, laterId, null, AgentMeetingLinksQuery())
        assertThat(empty.meetingLinks).isEmpty()
        assertThat(empty.hasMore).isFalse()
        assertThat(empty.callbackQueries).isEqualTo(2)
    }

    @Test
    fun `회의 페이지의 카드 조건을 제한 전에 적용하고 밖의 끝점과 철회된 명제는 연결에서 제외한다`() {
        val f = fixtures.memberWithNote()
        val earlier = fixtures.endedNote(f.project, f.userId)
        val later = fixtures.endedNote(f.project, f.userId)
        val earlierId = requireNotNull(earlier.id)
        val laterId = requireNotNull(later.id)
        val target = fixtures.proposals(earlierId, ProposalKind.DECISION to "철회할 결정").single()
        val source = fixtures.proposals(laterId, ProposalKind.DECISION to "현재 결정").single()
        fixtures.meetingAnalysis(
            later,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[] ,
            "taskChanges":[] ,
            "meetingLinks":[{"source":{"proposalId":"${source.proposalId}" ,
            "revision":1} ,
            "target":{"noteId":"$earlierId" ,
            "proposalId":"${target.proposalId}" ,
            "revision":1} ,
            "kind":"SUPERSEDES" ,
            "evidenceSequences":[] ,
            "reason":"변경"}] ,
            "agendaLinks":[]}""",
        )
        val first = page(f.projectId, null, null, null, 1)
        assertThat(first.meetings.single().noteId).isEqualTo(laterId)
        val second = page(f.projectId, null, first.nextStartedAt, first.nextNoteId, 1)
        assertThat(second.meetings.single().noteId).isEqualTo(earlierId)
        assertThat(second.hasMore).isFalse()
        assertThat(page(f.projectId, setOf(earlierId), null, null, 1).meetings.single().noteId).isEqualTo(earlierId)
        val scoped = service(f.projectId, laterId, setOf(laterId), AgentMeetingLinksQuery())
        assertThat(scoped.meetingLinks).isEmpty()
        assertThat(scoped.notes.map { it.noteId }).containsExactly(laterId)
        assertThatThrownBy { service(f.projectId, earlierId, setOf(laterId), AgentMeetingLinksQuery()) }
            .isInstanceOf(AgentQueryItemNotFoundException::class.java)
        val original = proposals.findAllByProposalId(earlierId, target.proposalId).single()
        repository.saveProposal(original.close(original.originChangeId, ProposalCloseReason.RETRACTED, "{}"))
        assertThat(service(f.projectId, laterId, null, AgentMeetingLinksQuery()).meetingLinks).isEmpty()
        assertThatThrownBy { service(f.projectId, laterId, null, AgentMeetingLinksQuery(afterLinkIndex = 1)) }
            .isInstanceOf(AgentQueryInvalidException::class.java)
    }

    @Test
    fun `callback 조회 예산을 넘으면 마지막 기존 요청 위치로 이어 읽고 새 성공분을 놓치지 않는다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        val success = fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[]}""",
        )
        repeat(31) {
            fixtures.meetingAnalysis(
                note,
                f.userId,
                relations = MeetingRegionStatus.FAILED,
            )
        }
        val first = service(f.projectId, noteId, null, AgentMeetingLinksQuery())
        assertThat(first.hasMore).isTrue()
        assertThat(first.requestId).isNull()
        assertThat(first.callbackQueries).isEqualTo(30)
        assertThat(first.stopReason).isEqualTo(KnowledgeTraversalStop.QUERY_LIMIT)
        val query =
            AgentMeetingLinksQuery(
                beforeCreatedAt = first.nextBeforeCreatedAt,
                beforeRequestId = first.nextBeforeRequestId,
            )
        val next = service(f.projectId, noteId, null, query)
        assertThat(next.requestId).isEqualTo(success.id)
        assertThat(next.callbackQueries).isEqualTo(3)
        assertThat(next.hasMore).isFalse()
        assertThat(meetings.findRelationsCallbacks(listOf(noteId))).hasSize(32)
    }

    @Test
    fun `같은 회의 관계와 충돌에서 선택한 과거 판과 승인 끝점을 보존한다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        val (source, target) = fixtures.proposals(
            noteId,
            ProposalKind.DECISION to "결정 원본",
            ProposalKind.ACTION_ITEM to "초기 업무",
        )
        val original = proposals.findAllByProposalId(noteId, target.proposalId).single()
        repository.saveProposal(original.revise(original.originChangeId, "변경된 업무", "{}"))
        val approved = fixtures.approvedNodes(f, ProposalKind.DECISION to "승인 결정").single()
        val from = """{"proposalId":"${source.proposalId}","revision":1}"""
        fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{
            "projectRelations":[],"taskChanges":[],
            "meetingLinks":[{"source":$from,"target":{"noteId":"$noteId","proposalId":"${target.proposalId}","revision":1},
            "kind":"CAUSES","evidenceSequences":[],"reason":"업무 근거"}],
            "conflicts":[{"source":$from,"target":{"type":"APPROVED","itemId":"${approved.itemId}","revision":1},
            "kind":"CONTRADICTS","evidenceSequences":[],"reason":"승인과 상충"}]}""",
        )
        val result = service(f.projectId, noteId, null, AgentMeetingLinksQuery())
        assertThat(result.meetingLinks.single().link.target.content).isEqualTo("초기 업무")
        assertThat(result.meetingLinks.single().link.target.revision).isEqualTo(1)
        assertThat(result.conflicts.single().link.target.itemId).isEqualTo(approved.itemId)
        assertThat(service(f.projectId, noteId, setOf(noteId), AgentMeetingLinksQuery()).conflicts).isEmpty()
    }

    @Test
    fun `SUMMARY만 있는 같은 회의 안건을 ordinal과 ref로 읽고 원본을 고정해 재개한다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        val values = tx.execute {
            val saved = agendas.replaceAll(
                noteId,
                listOf(
                    Agenda(null, noteId, "나중 안건", false, emptyList()),
                    Agenda(null, noteId, "앞선 안건", false, emptyList()),
                ),
                null,
            )
            agendas.replaceAll(noteId, saved.reversed(), null)
        }
        val before = requireNotNull(values[0].id)
        val after = requireNotNull(values[1].id)
        val payload = """{"headline":null,"decisions":[],"sections":[
            {"title":"나중 안건","ref":"a","agendaId":"$after","completed":false,"proposalIds":[],"description":[],"conclusions":[],"openItems":[]},
            {"title":"앞선 안건","ref":"b","agendaId":"$before","completed":false,"proposalIds":[],"description":[],"conclusions":[],"openItems":[]}],
            "asOfSequence":0,"agendaLinks":[
            {"source":{"ref":"a"},"target":{"noteId":"$noteId","ref":"b"}},
            {"source":{"ref":"a"},"target":{"noteId":"$noteId","ref":"b"}}]}"""
        val callback = fixtures.meetingAnalysisV2(
            note,
            f.userId,
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.SUMMARY),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"r1","result":$payload}""",
        )
        val first = service(f.projectId, noteId, null, AgentMeetingLinksQuery(limit = 1))
        assertThat(first.requestId).isNull()
        assertThat(first.summaryRequestId).isEqualTo(callback.id)
        assertThat(first.agendaLinks.single().link.target.agendaId).isEqualTo(before)
        fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            summaryResult = """{"headline":null,"decisions":[],"sections":[],"agendaLinks":[]}""",
        )
        val resume = AgentMeetingLinksQuery(
            afterLinkIndex = 1,
            limit = 1,
            summaryRequestId = first.summaryRequestId,
            phase = com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase.LINKS,
        )
        val next = service(f.projectId, noteId, null, resume)
        assertThat(next.agendaLinks.single().link.target.agendaId).isEqualTo(before)
        assertThat(service(f.projectId, noteId, null, resume)).isEqualTo(next)
        assertThat(service(f.projectId, noteId, null, AgentMeetingLinksQuery()).agendaLinks).isEmpty()
    }

    @Test
    fun `SUMMARY 탐색 예산 소진은 선택한 RELATIONS와 SUMMARY 위치를 함께 유지한다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[]}""",
            summaryResult = """{"headline":null,"decisions":[],"sections":[],"agendaLinks":[]}""",
        )
        repeat(30) {
            fixtures.meetingAnalysisV2(
                note,
                f.userId,
                listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.SUMMARY),
                """{"region":"SUMMARY","status":"FAILED","error":{"code":"MODEL","message":"fixture"}}""",
            )
        }
        val first = service(f.projectId, noteId, null, AgentMeetingLinksQuery())
        assertThat(first.phase).isEqualTo(com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase.SUMMARY)
        assertThat(first.hasMore).isTrue()
        val next = service(
            f.projectId,
            noteId,
            null,
            AgentMeetingLinksQuery(
                requestId = first.requestId,
                phase = first.phase,
                beforeCreatedAt = first.nextBeforeCreatedAt,
                beforeRequestId = first.nextBeforeRequestId,
            ),
        )
        assertThat(next.hasMore).isFalse()
        assertThat(next.requestId).isEqualTo(first.requestId)
        assertThat(next.summaryRequestId).isNotNull()
    }

    @Test
    fun `재연결 callback을 일반 RELATIONS 원문으로 해석하지 않는다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        val normal = fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[]}""",
        )
        val request = com.heymoa.analysis.domain.MeetingAnalysisRequest.create(
            TSID.Factory.getTsid().toString(),
            noteId,
            f.userId,
            "{}",
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.RELATIONS),
            com.heymoa.analysis.domain.MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION,
        )
        request.storeCallback("""{"status":"SUCCEEDED","groups":[]}""", Instant.now())
        requests.save(request)
        assertThat(service(f.projectId, noteId, null, AgentMeetingLinksQuery()).requestId).isEqualTo(normal.id)
    }

    @Test
    fun `옛 ordinal null 안건의 헤더도 읽는다`() {
        val f = fixtures.memberWithNote()
        val agenda = tx.execute {
            agendas.replaceAll(
                f.noteId,
                listOf(Agenda(null, f.noteId, "옛 안건", false, emptyList())),
                null,
            )
        }.single()
        tx.executeWithoutResult {
            entityManager.createQuery("update NoteAgendaEntity a set a.ordinal = null where a.id = :id")
                .setParameter("id", agenda.id).executeUpdate()
        }
        val header = agendaQueries.headers(f.noteId, null, 10).single()
        assertThat(header.agendaId).isEqualTo(agenda.id)
        assertThat(header.ordinal).isNull()
    }

    @Test
    fun `callback 예산 한 번이어도 두 원본 선택 뒤 페이지를 재개한다`() {
        val f = fixtures.memberWithNote()
        val note = fixtures.endedNote(f.project, f.userId)
        val noteId = requireNotNull(note.id)
        fixtures.meetingAnalysis(
            note,
            f.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[]}""",
            summaryResult = """{"headline":null,"decisions":[],"sections":[],"agendaLinks":[]}""",
        )
        val limited = GetAgentMeetingLinksService(
            meetings, reader, proposals, agendaQueries,
            AgentQueryProperties(maxRelationQueries = 1), summaries, agendaLinks, targets, knowledge,
        )
        val first = tx.execute { limited(f.projectId, noteId, null, AgentMeetingLinksQuery()) }
        assertThat(first.phase).isEqualTo(com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase.SUMMARY)
        val second = tx.execute {
            limited(f.projectId, noteId, null, AgentMeetingLinksQuery(requestId = first.requestId, phase = first.phase))
        }
        assertThat(second.phase).isEqualTo(com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase.LINKS)
        assertThat(second.nextLinkIndex).isZero()
        val third = tx.execute {
            limited(
                f.projectId,
                noteId,
                null,
                AgentMeetingLinksQuery(
                    requestId = second.requestId,
                    summaryRequestId = second.summaryRequestId,
                    phase = second.phase,
                ),
            )
        }
        assertThat(third.hasMore).isFalse()
        assertThat(third.callbackQueries).isEqualTo(1)
    }
}

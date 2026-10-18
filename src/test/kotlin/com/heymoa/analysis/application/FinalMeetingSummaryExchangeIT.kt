package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.application.ProjectMeetingLinksHandler
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Instant

class FinalMeetingSummaryExchangeIT(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val receive: ReceiveMeetingAnalysisCallbackService,
    private val reader: MeetingAnalysisCallbackReader,
    private val summary: GetMeetingReviewSummaryService,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val links: ProjectMeetingLinksHandler,
    private val agendas: AgendaRepository,
    private val diarizations: DiarizationJobRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val bodies: GetMeetingAnalysisRequestBodyService,
    private val source: ReadMeetingAnalysisSourceHandler,
    private val prior: ReadPriorNotesHandler,
    private val mapper: ObjectMapper,
    private val properties: AnalysisProperties,
    private val knowledge: ProjectKnowledgeRepository,
    private val jdbc: org.springframework.jdbc.core.JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private fun id() = TSID.Factory.getTsid().toString()

    @Test
    fun `담당 선도착 뒤 요약과 관계를 누적 수신해 정리와 안건 사슬과 강약 관계를 재조회한다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val proposals = fixtures.proposals(
            f.noteId,
            ProposalKind.ACTION_ITEM to "옛 작업을 진행한다",
            ProposalKind.DECISION to "옛 작업을 하지 않는다",
        )
        val first = proposals[0]
        val second = proposals[1]
        val task = fixtures.task(f.projectId, "이어서 확인할 작업")
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED, null) })
        jdbc.update("update notes set title = '' where id = ?", f.noteId)
        val a = id()
        val b = id()
        assertThat(capture.automatic(f.userId, f.noteId, a, MeetingAnalysisStage.SUMMARY_FIRST)).isTrue()
        assertThat(capture.automatic(f.userId, f.noteId, b, MeetingAnalysisStage.ITEM_ENRICHMENT)).isTrue()
        assertThat(capture.automatic(f.userId, f.noteId, id(), MeetingAnalysisStage.ITEM_ENRICHMENT)).isFalse()
        val runA = id()
        val runB = id()
        val enrichment = """{"region":"ITEM_ENRICHMENT","status":"SUCCEEDED",
            "resultVersion":"${id()}",
            "result":{"assignments":[]}}"""
        fun callback(run: String, status: String, vararg regions: String) =
            """{"schemaVersion":2,"runId":"$run","inputVersion":"input","status":"$status",
                "regions":[${regions.joinToString(",")}]}"""
        fun send(requestId: String, body: String) = receive(requestId, reader.read(requestId, body))
        send(b, callback(runB, "RUNNING", enrichment))
        assertThat(flow.flow(f.noteId).regions.associate { it.region to it.state })
            .containsEntry(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegionState.PENDING)
            .containsEntry(MeetingAnalysisRegion.ITEM_ENRICHMENT, MeetingAnalysisRegionState.SUCCEEDED)
        val summaryRegion = """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"${id()}",
            "result":{
            "asOfSequence":2,"headline":"작업 방향을 정했다","abstract":"기존 작업을 검토했다. 팀은 해당 작업을 중단하기로 했다.",
            "decisions":[],"sections":[
              {"ref":"a1","title":"기존 작업","completed":false,"proposalIds":["${first.proposalId}"],
                "summary":"진행하던 작업을 확인했다.","description":[],"conclusions":[],"openItems":[]},
              {"ref":"a2","title":"작업 중단","completed":true,"proposalIds":["${second.proposalId}"],
                "summary":"작업을 중단하기로 했다.","description":[],"conclusions":[],"openItems":[]}],
            "agendaLinks":[{"source":{"ref":"a2"},"target":{"noteId":"${f.noteId}","ref":"a1"}},
              {"source":{"ref":"a1"},"target":{"noteId":"${f.noteId}","ref":"a2"}}]}}"""
        val aRunning = callback(runA, "RUNNING", summaryRegion)
        send(a, aRunning)
        assertThat(notes.findById(f.noteId)?.title).isEqualTo("작업 방향을 정했다")
        tx.executeWithoutResult {
            val edited = requireNotNull(notes.findByIdForUpdate(f.noteId))
            edited.updateTitle("사람이 고친 제목")
            notes.save(edited)
        }
        send(a, callback(runA, "TERMINAL", summaryRegion))
        val rows = agendas.findAllByNoteId(f.noteId)
        assertThat(summary(f.userId, f.noteId).lead.map { it.text })
            .containsExactly("기존 작업을 검토했다. 팀은 해당 작업을 중단하기로 했다.")
        assertThat(reader.overview(requireNotNull(requests.findById(a)?.callbackBody)))
            .isEqualTo("기존 작업을 검토했다. 팀은 해당 작업을 중단하기로 했다.")
        assertThat(notes.findById(f.noteId)?.title).isEqualTo("사람이 고친 제목")
        val relationRegion = """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"${id()}",
            "result":{
            "projectRelations":[],"taskChanges":[],"agendaLinks":[],
            "conflicts":[{"source":{"proposalId":"${second.proposalId}","revision":1},
                "target":{"noteId":"${f.noteId}","proposalId":"${first.proposalId}","revision":1},
                "kind":"CANCELS","reason":"해당 작업을 하지 않기로 했다","evidenceSequences":[2]}],
            "meetingLinks":[{"source":{"proposalId":"${second.proposalId}","revision":1},
                "target":{"type":"APPROVED","itemId":"${task.id}","revision":1},
                "kind":"SUCCEEDS","reason":"다음 작업에서 이어 확인한다","evidenceSequences":[2]},
                {"source":{"proposalId":"${second.proposalId}","revision":1},
                "target":{"noteId":"${f.noteId}","proposalId":"${id()}","revision":1},
                "kind":"SUCCEEDS","reason":"사라진 대상","evidenceSequences":[]},
                {"source":{"proposalId":"${second.proposalId}","revision":1},
                "target":{"noteId":"${f.noteId}","proposalId":"${first.proposalId}","revision":0},
                "kind":"SUCCEEDS","reason":"잘못된 판","evidenceSequences":[]},
                {"source":{"proposalId":"${second.proposalId}","revision":1},
                "target":{"type":"APPROVED","itemId":"${task.id}","revision":0},
                "kind":"SUCCEEDS","reason":"승격 대상의 잘못된 판","evidenceSequences":[]}]}}"""
        val terminalB = callback(runB, "TERMINAL", enrichment, relationRegion)
        send(b, terminalB)
        send(b, terminalB)
        send(a, aRunning)
        task.revise(1, task.values().copy(content = "사람이 고친 작업"))
        knowledge.saveTask(task)
        val result = links.read(f.projectId, f.noteId)
        assertThat(result.conflicts.single().kind).isEqualTo("CANCELS")
        assertThat(result.conflicts.single().target.proposalId).isEqualTo(first.proposalId)
        assertThat(result.meetingLinks.single().kind).isEqualTo("SUCCEEDS")
        assertThat(result.meetingLinks.single().target.itemId).isEqualTo(task.id)
        assertThat(result.meetingLinks.single().target.revision).isEqualTo(1)
        assertThat(result.meetingLinks.single().target.content).isEqualTo("이어서 확인할 작업")
        assertThat(result.agendaLinks.single().source.agendaId).isEqualTo(rows[1].id)
        assertThat(result.agendaLinks.single().target.agendaId).isEqualTo(rows[0].id)
        assertThat(flow.flow(f.noteId).regions.map { it.state }).containsOnly(MeetingAnalysisRegionState.SUCCEEDED)
        assertThat(agendas.findAllByNoteId(f.noteId).map { it.id }).containsExactlyElementsOf(rows.map { it.id })
        val next = fixtures.note(f.project)
        val previous = tx.execute { prior.read(requireNotNull(next.id)) }!!.single()
        assertThat(previous.previousAgendas[rows[1].id]?.agendaId).isEqualTo(rows[0].id)
    }

    @Test
    fun `배포 전 구형 A 가 대기 중이어도 새 B 가 요약 본문을 폐기하지 않는다`() {
        val f = fixtures.memberWithNote()
        val a = id()
        val b = id()
        val body = """{"requestedRegions":["SUMMARY","RELATIONS"]}"""
        requests.save(
            MeetingAnalysisRequest.create(
                a,
                f.noteId,
                f.userId,
                body,
                listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            ),
        )
        assertThat(capture.automatic(f.userId, f.noteId, b, MeetingAnalysisStage.ITEM_ENRICHMENT)).isTrue()

        assertThat(bodies(a)).isEqualTo(body)
        assertThat(requests.findLatestPrimaryByNoteId(f.noteId)?.id).isEqualTo(a)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.RELATIONS)?.id).isEqualTo(b)
    }

    @Test
    fun `현재와 이전 입력은 실제 연결 업무의 완료 상태만 읽고 업무 없는 명제는 미상으로 둔다`() {
        val f = fixtures.memberWithNote()
        val proposals = fixtures.proposals(
            f.noteId,
            ProposalKind.ACTION_ITEM to "완료 업무",
            ProposalKind.ACTION_ITEM to "업무가 없는 명제",
        )
        val task = fixtures.task(f.projectId, taskStatus = KnowledgeTaskStatus.COMPLETED)
        fixtures.approvedTaskItem(f, requireNotNull(task.id), ReviewOriginalProposalRef(proposals[0].proposalId, 1))
        val current = tx.execute { source(f.userId, f.noteId) }!!
        assertThat(current.taskStatuses).containsEntry(proposals[0].proposalId, KnowledgeTaskStatus.COMPLETED)
            .doesNotContainKey(proposals[1].proposalId)
        val oldPayloads = MeetingAnalysisPayloadFactory(mapper, properties.copy(finalSummaryInputs = false))
        val oldPayload = mapper.readTree(
            oldPayloads.create(id(), current, f.userId, MeetingAnalysisStage.SUMMARY_FIRST),
        )
        assertThat(oldPayload["inputs"]["proposals"][0].has("taskStatus")).isFalse()
        val payloads = MeetingAnalysisPayloadFactory(mapper, properties.copy(finalSummaryInputs = true))
        val payload = mapper.readTree(payloads.create(id(), current, f.userId, MeetingAnalysisStage.SUMMARY_FIRST))
        assertThat(payload["inputs"]["proposals"][0]["taskStatus"].stringValue()).isEqualTo("COMPLETED")
        assertThat(payload["inputs"]["proposals"][1]["taskStatus"].isNull).isTrue()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val next = fixtures.note(f.project)
        val previous = tx.execute { prior.read(requireNotNull(next.id)) }!!.single()
        assertThat(previous.proposals.first().taskStatus).isEqualTo(KnowledgeTaskStatus.COMPLETED)
        assertThat(previous.proposals.last().taskStatus).isNull()
    }
}

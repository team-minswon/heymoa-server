package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MeetingAnalysisRequestIT(
    private val noteAgendas: com.heymoa.note.application.NoteAgendaRepository,
    private val noteParticipants: com.heymoa.note.application.NoteParticipantRepository,
    private val speakerLabels: com.heymoa.diarization.application.SpeakerAssignmentRepository,
    private val projectRepository: com.heymoa.project.application.ProjectRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val dispatch: DispatchMeetingAnalysisRequestHandler,
    private val receiver: ReceiveMeetingAnalysisCallbackService,
    private val callbackReader: com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader,
    private val recorder: RecordMeetingAnalysisResponseHandler,
    private val responseReader: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val sessions: TranscriptionSessionRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val mapper: ObjectMapper,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val diarizationJobs: com.heymoa.diarization.application.DiarizationJobRepository,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private fun receive(id: String, body: JsonNode) = receiver(id, callbackReader.read(body.toString()))

    private fun record(id: String, body: JsonNode) = recorder(id, responseReader.read(body.toString()))

    @Test
    fun `HTTP 재전달은 처음 저장한 본문을 그대로 보냅니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("request")
        val first = capture(fixture.userId, fixture.noteId, id)
        repeat(2) {
            MockServers.ai.enqueue(
                MockResponse().setResponseCode(
                    202,
                ).setHeader("Content-Type", "application/json").setBody(response(first, false).toString()),
            )
            dispatch(id)
            val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
            assertThat(sent.path).isEqualTo("/internal/v1/meeting-analyses")
            assertThat(sent.body.readUtf8()).isEqualTo(first)
        }
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }

    @Test
    fun `빈 종료 이력과 과거 null 종결의 순서 출처를 명시하며 원본을 누락하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeetingBy(fixture.userId, Instant.now())
        notes.save(note)
        val empty = mapper.readTree(
            capture(fixture.userId, fixture.noteId, TestTsid.of("empty")),
        )
        exportRequest("empty-meeting.json", empty.toString())
        val read = empty["inputs"]["read"]
        assertThat(read["applyOrderKnown"].booleanValue()).isTrue()
        assertThat(read["boundarySequence"].longValue()).isZero()
        assertThat(read.has("transcriptRevision") && read["transcriptRevision"].isNull).isTrue()
        assertThat(read.has("speakerSourceSegmentIds") && read["speakerSourceSegmentIds"].isNull).isTrue()
        TransactionTemplate(transactionManager).executeWithoutResult {
            val runId = io.hypersistence.tsid.TSID.Factory.getTsid().toString()
            runs.saveIfAbsent(TranscriptAnalysisRun.start(runId, fixture.noteId, 1, 1, emptyList()))
            requireNotNull(runs.findByIdForUpdate(runId)).reject("과거 실패", Instant.now())
        }
        val legacy = mapper.readTree(
            capture(fixture.userId, fixture.noteId, TestTsid.of("legacy-request")),
        )
        exportRequest("unknown-order.json", legacy.toString())
        assertThat(legacy["inputs"]["read"]["applyOrderKnown"].booleanValue()).isFalse()
        assertThat(legacy["inputs"]["read"]["applies"].single()["status"].textValue()).isEqualTo("REJECTED_INVALID")
    }

    @Test
    fun `HTTP 종결 200은 callback 본문 수신을 대신하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("terminal")
        val body = capture(fixture.userId, fixture.noteId, id)
        MockServers.ai.enqueue(
            MockResponse().setResponseCode(
                200,
            ).setHeader("Content-Type", "application/json").setBody(response(body, true).toString()),
        )
        dispatch(id)
        assertThat(requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()).isEqualTo(body)
        assertThat(requests.findById(id)?.runId).isEqualTo(TestTsid.of("ai-run"))
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }

    @Test
    fun `선행 callback의 실패 본문을 중복과 늦은 접수 응답이 덮지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("callback-first")
        val body = capture(fixture.userId, fixture.noteId, id)
        val callback = response(body, true)
        receive(id, callback)
        receive(id, callback.deepCopy())
        record(id, response(body, false))
        assertThat(mapper.readTree(requests.findById(id)?.callbackBody)).isEqualTo(callback)
        callback.put("inputVersion", "different")
        assertThatThrownBy { receive(id, callback) }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        assertThat(requests.findById(id)?.inputVersion).isEqualTo("input-version")
    }

    @Test
    fun `callback 트랜잭션 실패는 실행 연결과 종결 본문을 함께 롤백합니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("rollback")
        val body = capture(fixture.userId, fixture.noteId, id)
        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                receive(id, response(body, true))
                error("저장 이후 실패 주입")
            }
        }.isInstanceOf(IllegalStateException::class.java)
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(requests.findById(id)?.callbackBody).isNull()
        receive(id, response(body, true))
        assertThat(requests.findById(id)?.callbackBody).isNotNull()
    }

    @Test
    fun `실패 영역과 빈 성공 영역을 독립 보관하고 외부 참조는 거부합니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("partial")
        val body = capture(fixture.userId, fixture.noteId, id)
        val callback = response(body, true)
        val relations = callback["regions"][0] as ObjectNode
        relations.remove("error")
        relations.put("status", "SUCCEEDED").put("resultVersion", TestTsid.of("relations"))
        relations.set<JsonNode>("result", mapper.readTree("""{"contexts":[],"relations":[]}"""))
        val invalid = callback.deepCopy()
        (invalid["regions"][0]["result"] as ObjectNode).set<JsonNode>(
            "contexts",
            mapper.readTree(
                """[{"proposal":{"proposalId":"0000000000001","revision":1},"explanation":"근거","citations":[],"judgment":"PROPOSED"}]""",
            ),
        )
        assertThatThrownBy { receive(id, invalid) }.isInstanceOf(MeetingAnalysisResultInvalidException::class.java)
        assertThat(requests.findById(id)?.callbackBody).isNull()
        receive(id, callback)
        assertThat(
            mapper.readTree(requests.findById(id)?.callbackBody)["regions"][0]["status"].textValue(),
        ).isEqualTo("SUCCEEDED")
        assertThat(
            mapper.readTree(requests.findById(id)?.callbackBody)["regions"][1]["status"].textValue(),
        ).isEqualTo("FAILED")
    }

    @Test
    fun `권한 없이 원본을 읽어 요청을 보관하지 못합니다`() {
        val fixture = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        assertThatThrownBy { capture(outsider.userId, fixture.noteId, TestTsid.of("forbidden")) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `실제 명제 참조와 근거를 전송하고 새 관계 kind를 그대로 보존합니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeetingBy(fixture.userId, Instant.now())
        notes.save(note)
        val session = sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(session.id), fixture.noteId, 1, "원본 발화", 0, 1_000),
        )
        diarizationJobs.save(
            com.heymoa.diarization.domain.DiarizationJob.create(fixture.noteId).apply {
                completeMapping(
                    listOf(com.heymoa.diarization.domain.DiarizationSegmentMapping(requireNotNull(segment.id), null)),
                    Instant.now(),
                )
            },
        )
        val citation = Citation(
            requireNotNull(segment.id),
            CitationRole.SUPPORTS,
            "{}",
        )
        val deltas = listOf(
            ProposalKind.DECISION,
            ProposalKind.ACTION_ITEM,
        ).map {
            ProposalDelta(
                CreateOperation,
                null,
                it,
                "저장 내용",
                emptyList(),
                listOf(citation),
                "{}",
                "{}",
            )
        }
        apply(
            ApplyTranscriptAnalysisRunCommand(
                fixture.noteId,
                TestTsid.of("source-run"),
                1,
                1,
                deltas,
                emptyList(),
            ),
        )
        val id = io.hypersistence.tsid.TSID.Factory.getTsid().toString()
        val body = capture(fixture.userId, fixture.noteId, id)
        exportRequest("proposals-meeting.json", body)
        val input = mapper.readTree(body)["inputs"]
        assertThat(input["proposals"].size()).isEqualTo(2)
        assertThat(input["proposals"][0]["citations"][0]["segmentId"].textValue()).isEqualTo(segment.id)
        assertThat(input["read"]["applyOrderKnown"].booleanValue()).isTrue()
        val callback = response(body, true)
        val region = callback["regions"][0] as ObjectNode
        region.remove("error")
        region.put("status", "SUCCEEDED").put("resultVersion", TestTsid.of("future-result"))
        val result = region.putObject("result")
        result.putArray("contexts")
        val relation = result.putArray("relations").addObject()
        relation.set<JsonNode>("source", input["proposals"][0]["reference"])
        relation.set<JsonNode>("target", input["proposals"][1]["reference"])
        relation.put("kind", "FUTURE_AI_KIND").put("definitionVersion", 7).put("label", "생성 당시 이름")
            .put("judgment", "PROPOSED").put("reason", "원본에 근거한 제안")
        relation.putArray("citations").add(segment.id)
        receive(id, callback)
        assertThat(
            mapper.readTree(requests.findById(id)?.callbackBody)["regions"][0]["result"]["relations"][0],
        ).isEqualTo(relation)
    }

    @Test
    fun `화자 id 는 지정과 무관하게 라벨이고 참여자·사전 안건·기준 날짜·프로젝트 판·권한 문맥을 싣습니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeetingBy(fixture.userId, Instant.now())
        notes.save(note)
        val session = sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now()))
        segments.save(
            TranscriptSegment.create(requireNotNull(session.id), fixture.noteId, 1, "라벨 발화", 1_500, 2_000).apply {
                assignSpeaker("S1")
            },
        )
        val participant = noteParticipants.saveAll(
            listOf(com.heymoa.note.domain.NoteParticipant.member(fixture.noteId, fixture.userId)),
        ).single()
        speakerLabels.save(
            com.heymoa.diarization.domain.SpeakerAssignment.create(
                fixture.noteId,
                "S1",
                participant.id,
                fixture.userId,
            ),
        )

        val agenda = noteAgendas.save(com.heymoa.note.domain.NoteAgenda.create(fixture.noteId, fixture.userId, "배포 일정"))

        val body = mapper.readTree(capture(fixture.userId, fixture.noteId, TestTsid.of("label-first")))

        assertThat(body["workspaceId"].textValue()).isEqualTo(fixture.workspaceId)
        assertThat(body["requestedBy"].textValue()).isEqualTo(fixture.userId)
        assertThat(
            body["requestedRegions"].map {
                it.textValue()
            },
        ).containsExactly("RELATIONS", "EVALUATION", "SUMMARY")
        val input = body["inputs"]
        val utterance = input["utterances"].single()
        assertThat(utterance["speakerId"].textValue()).isEqualTo("label:S1")
        assertThat(utterance["startedAtMs"].longValue()).isEqualTo(1_500)
        assertThat(input["speakers"].single()["name"].textValue()).isEqualTo(fixture.user.name)
        val person = input["participants"].single()
        assertThat(person["type"].textValue()).isEqualTo("USER")
        assertThat(person["id"].textValue()).isEqualTo(fixture.userId)
        assertThat(person["name"].textValue()).isEqualTo(fixture.user.name)
        val agendaInput = input["agendas"].single()
        assertThat(agendaInput["agendaId"].textValue()).isEqualTo(agenda.id)
        assertThat(agendaInput["content"].textValue()).isEqualTo("배포 일정")
        val endedAt = requireNotNull(requireNotNull(notes.findById(fixture.noteId)).meetingEndedAt)
        assertThat(input["analysisDate"].textValue())
            .isEqualTo(endedAt.atZone(java.time.ZoneId.of("Asia/Seoul")).toLocalDate().toString())
        assertThat(input["approvalVersion"].longValue())
            .isEqualTo(requireNotNull(projectRepository.findById(fixture.projectId)).approvalVersion)
    }

    @Test
    fun `화자 분리 잡 없이 끝난 회의는 화자 정보 없이 요청합니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeetingBy(fixture.userId, Instant.now())
        notes.save(note)
        val session = sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now()))
        segments.save(TranscriptSegment.create(requireNotNull(session.id), fixture.noteId, 1, "화자 없는 발화", 0, 1_000))

        val input = mapper.readTree(capture(fixture.userId, fixture.noteId, TestTsid.of("no-speakers")))["inputs"]

        fun JsonNode.absent(field: String) = path(field).let { it.isNull || it.isMissingNode }
        assertThat(input["read"]["speakersProcessed"].booleanValue()).isFalse()
        assertThat(input["read"].absent("speakerSourceSegmentIds")).isTrue()
        assertThat(input["utterances"].single().absent("speakerId")).isTrue()
        assertThat(input["speakers"]).isEmpty()
    }

    private fun response(requestBody: String, terminal: Boolean): ObjectNode =
        meetingAnalysisResponse(mapper, requestBody, terminal)

    private fun exportRequest(name: String, body: String) {
        val directory = System.getenv("APP460_CONTRACT_EXPORT_DIR") ?: return
        val path = java.nio.file.Path.of(directory)
        java.nio.file.Files.createDirectories(path)
        java.nio.file.Files.writeString(path.resolve(name), body)
    }
}

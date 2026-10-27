package com.heymoa.analysis.domain

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.user.application.ChangeUserLanguageService
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Instant

class MeetingAnalysisRequestIT(
    private val noteAgendas: com.heymoa.note.application.AgendaRepository,
    private val noteParticipants: com.heymoa.note.application.NoteParticipantRepository,
    private val speakerLabels: com.heymoa.diarization.application.SpeakerAssignmentRepository,
    private val projectRepository: com.heymoa.project.application.ProjectRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val changeLanguage: ChangeUserLanguageService,
    private val start: StartTranscriptionSessionService,
    private val requestBody: GetMeetingAnalysisRequestBodyService,
    private val receiver: ReceiveMeetingAnalysisCallbackService,
    private val callbackReader: com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val mapper: ObjectMapper,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val diarizationJobs: com.heymoa.diarization.application.DiarizationJobRepository,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `영어 회의 분석은 캡처한 최상위 언어를 재조회에도 유지합니다`() {
        val f = fixtures.memberWithNote()
        changeLanguage(f.userId, Language.EN)
        start(StartTranscriptionSessionCommand(f.userId, f.noteId))
        val note = requireNotNull(notes.findById(f.noteId))
        note.endMeeting(Instant.parse("2026-10-27T08:00:00Z"))
        notes.save(note)
        val id = TestTsid.of("english-language")
        val body = mapper.readTree(capture(f.userId, f.noteId, id))
        assertThat(body["language"].stringValue()).isEqualTo("en")
        assertThat(body["inputs"].has("language")).isFalse()
        assertThat(body["inputs"]["analysisDate"].stringValue()).isEqualTo("2026-10-27")
        exportRequest("english-language.request.json", body.toString())

        changeLanguage(f.userId, Language.KO)
        assertThat(mapper.readTree(requestBody(id))["language"].stringValue()).isEqualTo("en")
        val next = mapper.readTree(capture(f.userId, f.noteId, TestTsid.of("english-again")))
        assertThat(next["language"].stringValue()).isEqualTo("en")
    }

    @Test
    fun `언어가 없는 옛 회의의 분석 본문은 필드를 생략합니다`() {
        val f = fixtures.memberWithNote()
        val body = mapper.readTree(capture(f.userId, f.noteId, TestTsid.of("no-language")))
        assertThat(body.has("language")).isFalse()
    }

    private fun receive(id: String, body: JsonNode) = receiver(id, callbackReader.read(id, body.toString()))

    @Test
    fun `빈 종료 이력과 과거 null 종결의 순서 출처를 명시하며 원본을 누락하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeeting(Instant.now())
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
            val run = requireNotNull(runs.findByIdForUpdate(runId))
            run.reject("과거 실패", Instant.now())
            runs.save(run)
        }
        val legacy = mapper.readTree(
            capture(fixture.userId, fixture.noteId, TestTsid.of("legacy-request")),
        )
        exportRequest("unknown-order.json", legacy.toString())
        assertThat(legacy["inputs"]["read"]["applyOrderKnown"].booleanValue()).isFalse()
        assertThat(legacy["inputs"]["read"]["applies"].single()["status"].stringValue()).isEqualTo("REJECTED_INVALID")
    }

    @Test
    fun `선행 callback의 실패 본문을 중복이 덮지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("callback-first")
        val body = capture(fixture.userId, fixture.noteId, id)
        val callback = response(body, true)
        receive(id, callback)
        receive(id, callback.deepCopy())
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
        relations.set("result", mapper.readTree("""{"contexts":[],"relations":[]}"""))
        val invalid = callback.deepCopy()
        (invalid["regions"][0]["result"] as ObjectNode).set(
            "contexts",
            mapper.readTree(
                """[{"proposal":{"proposalId":"0000000000001","revision":1},"explanation":"근거","citations":[],"judgment":"PROPOSED"}]""",
            ),
        )
        assertThatThrownBy { receive(id, invalid) }.isInstanceOf(AiResultInvalidException::class.java)
        assertThat(requests.findById(id)?.callbackBody).isNull()
        receive(id, callback)
        assertThat(
            mapper.readTree(requests.findById(id)?.callbackBody)["regions"][0]["status"].stringValue(),
        ).isEqualTo("SUCCEEDED")
        assertThat(
            mapper.readTree(requests.findById(id)?.callbackBody)["regions"][1]["status"].stringValue(),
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
        note.endMeeting(Instant.now())
        notes.save(note)
        val session = fixtures.session(fixture.noteId)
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
        assertThat(input["proposals"][0]["citations"][0]["segmentId"].stringValue()).isEqualTo(segment.id)
        assertThat(input["read"]["applyOrderKnown"].booleanValue()).isTrue()
        val callback = response(body, true)
        val region = callback["regions"][0] as ObjectNode
        region.remove("error")
        region.put("status", "SUCCEEDED").put("resultVersion", TestTsid.of("future-result"))
        val result = region.putObject("result")
        result.putArray("contexts")
        val relation = result.putArray("relations").addObject()
        relation.set("source", input["proposals"][0]["reference"])
        relation.set("target", input["proposals"][1]["reference"])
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
        note.endMeeting(Instant.now())
        notes.save(note)
        val session = fixtures.session(fixture.noteId)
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

        val agenda = org.springframework.transaction.support.TransactionTemplate(transactionManager).execute {
            noteAgendas.replaceAll(
                fixture.noteId,
                listOf(com.heymoa.note.domain.Agenda(null, fixture.noteId, "배포 일정", false, emptyList())),
                1,
            ).single()
        }!!

        val body = mapper.readTree(capture(fixture.userId, fixture.noteId, TestTsid.of("label-first")))

        assertThat(body["workspaceId"].stringValue()).isEqualTo(fixture.workspaceId)
        assertThat(body["requestedBy"].stringValue()).isEqualTo(fixture.userId)
        assertThat(
            body["requestedRegions"].values().map {
                it.stringValue()
            },
        ).containsExactly("RELATIONS", "EVALUATION", "SUMMARY", "ITEM_ENRICHMENT")
        val input = body["inputs"]
        val utterance = input["utterances"].single()
        assertThat(utterance["speakerId"].stringValue()).isEqualTo("label:S1")
        assertThat(utterance["startedAtMs"].longValue()).isEqualTo(1_500)
        assertThat(input["speakers"].single()["name"].stringValue()).isEqualTo(fixture.user.name)
        val person = input["participants"].single()
        assertThat(person["type"].stringValue()).isEqualTo("USER")
        assertThat(person["id"].stringValue()).isEqualTo(fixture.userId)
        assertThat(person["name"].stringValue()).isEqualTo(fixture.user.name)
        val agendaInput = input["agendas"].single()
        assertThat(agendaInput["agendaId"].stringValue()).isEqualTo(agenda.id)
        assertThat(agendaInput["content"].stringValue()).isEqualTo("배포 일정")
        val endedAt = requireNotNull(requireNotNull(notes.findById(fixture.noteId)).meetingEndedAt)
        assertThat(input["analysisDate"].stringValue())
            .isEqualTo(endedAt.atZone(java.time.ZoneId.of("Asia/Seoul")).toLocalDate().toString())
        assertThat(input["approvalVersion"].longValue())
            .isEqualTo(requireNotNull(projectRepository.findById(fixture.projectId)).approvalVersion)
    }

    @Test
    fun `화자 분리 잡 없이 끝난 회의는 화자 정보 없이 요청합니다`() {
        val fixture = fixtures.memberWithNote()
        val note = requireNotNull(notes.findById(fixture.noteId))
        note.startMeetingBy(fixture.userId)
        note.endMeeting(Instant.now())
        notes.save(note)
        val session = fixtures.session(fixture.noteId)
        segments.save(TranscriptSegment.create(requireNotNull(session.id), fixture.noteId, 1, "화자 없는 발화", 0, 1_000))

        val input = mapper.readTree(capture(fixture.userId, fixture.noteId, TestTsid.of("no-speakers")))["inputs"]

        assertThat(input["read"]["speakersProcessed"].booleanValue()).isFalse()
        assertThat(input["read"].path("speakerSourceSegmentIds").isNull).isTrue()
        assertThat(input["utterances"].single().path("speakerId").isNull).isTrue()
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

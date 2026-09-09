package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class MeetingAnalysisRegenerationIT(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val create: CreateMeetingReviewService,
    private val add: AddMeetingReviewItemService,
    private val capture: CaptureMeetingAnalysisRequestService,
    private val receiver: ReceiveMeetingAnalysisCallbackService,
    private val callbackReader: com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader,
    private val recorder: RecordMeetingAnalysisResponseHandler,
    private val responseReader: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
    private val requests: MeetingAnalysisRequestRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val mapper: ObjectMapper,
) : AbstractIntegrationTest() {
    private fun receive(id: String, body: JsonNode) = receiver(id, callbackReader.read(body.toString()))

    private fun record(id: String, body: JsonNode) = recorder(id, responseReader.readStored(body.toString()))

    @Test
    fun `연속 평가 재생성에도 관계 성공의 최초 실행 참조를 보존합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val firstId = TSID.Factory.getTsid().toString()
        val firstBody = capture(f.userId, f.noteId, firstId, review.revision)
        val first = meetingAnalysisResponse(mapper, firstBody, true).apply {
            put("runId", TSID.Factory.getTsid().toString())
            val relations = get("regions")[0] as ObjectNode
            relations.remove("error")
            relations.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
            relations.putObject("result").apply {
                putArray("relations")
                putArray("contexts")
            }
        }
        receive(firstId, first)
        val original = mapper.createObjectNode().apply {
            put("region", "RELATIONS")
            set<JsonNode>("runId", first["runId"])
            set<JsonNode>("resultVersion", first["regions"][0]["resultVersion"])
        }
        var previousId = firstId
        repeat(2) {
            val id = TSID.Factory.getTsid().toString()
            val body =
                capture(f.userId, f.noteId, id, review.revision, previousId, listOf(MeetingAnalysisRegion.EVALUATION))
            assertThat(mapper.readTree(body)["inputs"]).isEqualTo(mapper.readTree(firstBody)["inputs"])
            val callback = meetingAnalysisResponse(mapper, body, true).apply {
                put("runId", TSID.Factory.getTsid().toString())
                set<JsonNode>("previousRunId", mapper.readTree(body)["previousRunId"])
                val evaluation = get("regions")[1]
                putArray("regions").add(evaluation)
                putArray("retainedResults").add(original)
            }
            val forged = callback.deepCopy().apply {
                (get("retainedResults")[0] as ObjectNode).put("runId", TSID.Factory.getTsid().toString())
            }
            assertThatThrownBy { receive(id, forged) }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
            assertThat(requests.findById(id)?.runId).isNull()
            assertThatThrownBy { receive(id, callback.deepCopy().put("inputVersion", "different-input")) }
                .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
            receive(id, callback)
            receive(id, callback)
            record(id, callback)
            assertThat(mapper.readTree(requireNotNull(requests.findById(id)?.callbackBody))["retainedResults"].single())
                .isEqualTo(original)
            assertThat(
                capture(f.userId, f.noteId, id, review.revision, previousId, listOf(MeetingAnalysisRegion.EVALUATION)),
            )
                .isEqualTo(body)
            assertThatThrownBy {
                capture(f.userId, f.noteId, id, review.revision, previousId, listOf(MeetingAnalysisRegion.RELATIONS))
            }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
            previousId = id
        }
    }

    @Test
    fun `이전 종결 본문과 미요청 성공이 없으면 부분 재생성을 거부합니다`() {
        val f = fixtures.memberWithNote()
        val firstId = TSID.Factory.getTsid().toString()
        val firstBody = capture(f.userId, f.noteId, firstId)
        assertThatThrownBy {
            capture(
                f.userId,
                f.noteId,
                TSID.Factory.getTsid().toString(),
                requestedRegions = listOf(MeetingAnalysisRegion.EVALUATION),
            )
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        assertThatThrownBy {
            capture(f.userId, f.noteId, TSID.Factory.getTsid().toString(), previousRequestId = firstId)
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        receive(firstId, meetingAnalysisResponse(mapper, firstBody, true))
        assertThatThrownBy {
            capture(
                f.userId,
                f.noteId,
                TSID.Factory.getTsid().toString(),
                previousRequestId = firstId,
                requestedRegions = listOf(MeetingAnalysisRegion.EVALUATION),
            )
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        val both = capture(f.userId, f.noteId, TSID.Factory.getTsid().toString(), previousRequestId = firstId)
        assertThat(mapper.readTree(both)["previousRunId"].textValue()).isEqualTo(requests.findById(firstId)?.runId)
    }

    @Test
    fun `검토본 또는 원본이 바뀌면 이전 실행을 새 입력에 재사용하지 않습니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val firstId = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.noteId, firstId, review.revision)
        receive(firstId, meetingAnalysisResponse(mapper, body, true))
        val changed = add(f.userId, f.noteId, review.revision, ProposalKind.INSIGHT, "사람 추가")
        assertThatThrownBy {
            capture(f.userId, f.noteId, TSID.Factory.getTsid().toString(), changed.revision, firstId)
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        val freshId = TSID.Factory.getTsid().toString()
        val fresh = capture(f.userId, f.noteId, freshId, changed.revision)
        assertThat(mapper.readTree(fresh)["previousRunId"].isNull).isTrue()
        receive(
            freshId,
            meetingAnalysisResponse(mapper, fresh, true).put("runId", TSID.Factory.getTsid().toString()),
        )
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "뒤늦은 원본", 0, 1_000))
        val rejectedId = TSID.Factory.getTsid().toString()
        assertThatThrownBy { capture(f.userId, f.noteId, rejectedId, changed.revision, freshId) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        assertThat(requests.findById(rejectedId)).isNull()
        assertThat(capture(f.userId, f.noteId, freshId, changed.revision)).isEqualTo(fresh)
    }
}

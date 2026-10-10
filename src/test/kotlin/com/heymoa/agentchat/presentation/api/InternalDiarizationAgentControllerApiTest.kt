package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/** 에이전트의 화자 지정 세 경로가 지정을 **저장하는지** 다시 읽어 봅니다. 응답 모양은 DocsTest 가 봅니다. */
class InternalDiarizationAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val speakers: SpeakerAssignmentRepository,
    private val segmentSpeakers: SegmentSpeakerAssignmentRepository,
    private val participants: NoteParticipantRepository,
) : AbstractApiTest() {
    @Test
    fun `화자 여럿을 한 번에 지정하면 라벨마다 저장된다`() {
        val t = fixtures.liveTurn()
        fixtures.diarizedNote(t.f, "A", "B")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.SPEAKERS_ASSIGN)

        write(t, approvalId, """{"assignments":[{"label":"A","userId":"${t.userId}"},{"label":"B"}]}""")
            .put("/internal/v1/notes/{noteId}/speakers", t.f.noteId)
            .then().statusCode(200)
            .body("data.target.kind", equalTo("SPEAKERS"))

        assertThat(speakers.findByNoteIdAndSpeakerLabel(t.f.noteId, "A")?.participantId).isEqualTo(participantOf(t))
        assertThat(speakers.findByNoteIdAndSpeakerLabel(t.f.noteId, "B")).isNotNull()
    }

    @Test
    fun `라벨 하나를 지정하면 저장된다`() {
        val t = fixtures.liveTurn()
        fixtures.diarizedNote(t.f, "A")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.SPEAKER_LABEL_ASSIGN)

        write(t, approvalId, """{"userId":"${t.userId}"}""")
            .put("/internal/v1/notes/{noteId}/speakers/{label}", t.f.noteId, "A")
            .then().statusCode(200)
            .body("data.target.kind", equalTo("SPEAKERS"))

        assertThat(speakers.findByNoteIdAndSpeakerLabel(t.f.noteId, "A")?.participantId).isEqualTo(participantOf(t))
    }

    @Test
    fun `발화 하나의 화자를 지정하면 저장된다`() {
        val t = fixtures.liveTurn()
        val segmentId = fixtures.diarizedNote(t.f, "A").getValue("A")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.SEGMENT_SPEAKER_ASSIGN)

        write(t, approvalId, """{"userId":"${t.userId}"}""")
            .put("/internal/v1/notes/{noteId}/segments/{segmentId}/speaker", t.f.noteId, segmentId)
            .then().statusCode(200)
            .body("data.target.kind", equalTo("SEGMENT"))
            .body("data.target.id", equalTo(segmentId))

        assertThat(segmentSpeakers.findBySegmentId(segmentId)?.participantId).isEqualTo(participantOf(t))
    }

    private fun participantOf(t: LiveTurn) = participants.findByNoteIdAndUserId(t.f.noteId, t.userId)?.id

    private fun write(t: LiveTurn, approvalId: String, body: String) =
        given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .body(body)
}

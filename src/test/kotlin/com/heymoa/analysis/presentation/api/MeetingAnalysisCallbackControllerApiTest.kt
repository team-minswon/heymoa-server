package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.ReadMeetingAnalysisFlowHandler
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode

class MeetingAnalysisCallbackControllerApiTest(
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val deleteNote: DeleteNoteService,
    private val jdbc: JdbcTemplate,
) : AbstractApiTest() {
    @Test
    fun `종결 저장 후 204로 확인하고 중복은 같은 결과로 수렴합니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("callback-http")
        val body = capture(fixture.userId, fixture.noteId, id)
        val callback = meetingAnalysisResponse(mapper, body, true)
        repeat(2) {
            given().header("X-Internal-Token", "test-internal-token").body(callback.toString())
                .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(204)
        }
        assertThat(mapper.readTree(requests.findById(id)?.callbackBody)).isEqualTo(callback)
        callback.put("inputVersion", "changed")
        given().header("X-Internal-Token", "test-internal-token").body(callback.toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(409)
        assertThat(requests.findById(id)?.inputVersion).isEqualTo("input-version")
    }

    @Test
    fun `미종결 본문을 저장하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("invalid-callback-http")
        val body = capture(fixture.userId, fixture.noteId, id)
        given().header("X-Internal-Token", "test-internal-token")
            .body(meetingAnalysisResponse(mapper, body, false).toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(400)
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }

    @Test
    fun `요청 밖 명제를 가리켜 거절한 콜백 뒤 흐름은 곧바로 분석 실패이고 다시 요청할 수 있습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("rejected-rule-callback")
        val outsider = """{"proposalId":"${TestTsid.of("outsider-proposal")}","revision":1}"""

        post(id, relations(capture(fixture.userId, fixture.noteId, id), listOf(assignment(outsider))), 400)

        assertThat(requests.findById(id)?.callbackBody).isNull()
        assertThat(flow(fixture.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)
        capture.retryable(fixture.userId, fixture.noteId, TestTsid.of("retry-after-rejection"))
        assertThat(flow(fixture.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYZING)
    }

    @Test
    fun `모양이 깨져 거절한 콜백 뒤에도 흐름은 곧바로 분석 실패입니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("rejected-field-callback")
        val outsider = """{"proposalId":"${TestTsid.of("twice-proposal")}","revision":1}"""

        post(id, relations(capture(fixture.userId, fixture.noteId, id), List(2) { assignment(outsider) }), 400)

        assertThat(flow(fixture.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)
    }

    /** 노트 삭제가 커밋된 뒤 늦게 도착한 콜백이 지운 노트 밑에 검토본·안건을 되살리지 않는다. */
    @Test
    fun `노트를 지운 뒤 도착한 콜백은 404 이고 검토본과 안건을 만들지 않습니다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val id = TestTsid.of("callback-after-delete")
        val callback = meetingAnalysisResponse(mapper, capture(fixture.userId, fixture.noteId, id), true)

        deleteNote(fixture.userId, fixture.noteId)
        post(id, callback.toString(), 404)

        listOf("meeting_reviews", "note_agendas").forEach { table ->
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM $table WHERE note_id = ?", Int::class.java, fixture.noteId),
            )
                .isZero()
        }
    }

    private fun post(id: String, body: String, status: Int) {
        given().header("X-Internal-Token", "test-internal-token").body(body)
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(status)
    }

    private fun relations(requestBody: String, assignments: List<String>): String {
        val callback = meetingAnalysisResponse(mapper, requestBody, true)
        val region = callback["regions"].single { it["region"].stringValue() == "RELATIONS" } as ObjectNode
        region.remove("error")
        region.put("status", "SUCCEEDED").put("resultVersion", TestTsid.of("relations-version"))
        region.set(
            "result",
            mapper.readTree(
                """{"contexts":[],"relations":[],"assignments":[${assignments.joinToString(",")}],""" +
                    """"projectRelations":[],"taskChanges":[]}""",
            ),
        )
        return callback.toString()
    }

    private fun assignment(proposal: String) =
        """{"proposal":$proposal,"assignee":null,"assigneeCandidates":[],"due":null,"dueCandidates":[],"citations":[]}"""
}

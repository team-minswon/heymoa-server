package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.RecordMeetingAnalysisRejectionHandler
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InternalMeetingAnalysisControllerApiTest(
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val recordRejection: RecordMeetingAnalysisRejectionHandler,
    private val deleteNote: DeleteNoteService,
    private val fixtures: Fixtures,
) : AbstractApiTest() {
    @Test
    fun `보관한 요청 본문을 한 글자도 바꾸지 않고 돌려준다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val id = TestTsid.of("body-get")
        val body = capture(fixture.userId, fixture.noteId, id)

        val response = get(id).then().statusCode(200).contentType("application/json").extract().asString()

        assertThat(response).isEqualTo(body)
    }

    @Test
    fun `없는 요청은 404다`() {
        get(TestTsid.of("missing")).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo("MEETING_ANALYSIS_REQUEST_NOT_FOUND") }
    }

    @Test
    fun `같은 노트에 새 요청이 보관되면 옛 요청 본문은 404이고 새 요청 본문은 준다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val old = TestTsid.of("body-superseded")
        val new = TestTsid.of("body-superseding")
        capture(fixture.userId, fixture.noteId, old)
        val newBody = capture(fixture.userId, fixture.noteId, new)

        get(old).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo("MEETING_ANALYSIS_REQUEST_NOT_FOUND") }
        assertThat(get(new).then().statusCode(200).extract().asString()).isEqualTo(newBody)
    }

    // 흐름 상태가 곧바로 분석 실패로 보는 요청이다. 중복 큐 메시지가 본문을 받아 가면 실패한 작업을 다시 돌린다
    @Test
    fun `최신 요청의 RELATIONS 가 실패한 콜백을 받았으면 본문은 404다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val request = fixtures.meetingAnalysis(fixture.note, fixture.userId, relations = MeetingRegionStatus.FAILED)

        get(request.id).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo("MEETING_ANALYSIS_REQUEST_NOT_FOUND") }
    }

    @Test
    fun `최신 요청의 콜백을 계약 위반으로 거절했으면 본문은 404다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val id = TestTsid.of("body-rejected")
        capture(fixture.userId, fixture.noteId, id)
        recordRejection(id, AiResultInvalidException(id))

        get(id).then().statusCode(404)
    }

    @Test
    fun `노트를 지우면 그 노트의 요청 본문은 404다`() {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val id = TestTsid.of("body-deleted")
        capture(fixture.userId, fixture.noteId, id)

        deleteNote(fixture.userId, fixture.noteId)

        get(id).then().statusCode(404)
    }

    private fun get(requestId: String) = given().header("X-Internal-Token", "test-internal-token")
        .get("/internal/v1/meeting-analyses/$requestId")
}

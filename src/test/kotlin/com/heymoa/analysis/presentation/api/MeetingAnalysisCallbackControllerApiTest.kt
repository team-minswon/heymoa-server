package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.meetingAnalysisResponse
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MeetingAnalysisCallbackControllerApiTest(
    private val capture: CaptureMeetingAnalysisRequestService,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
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
    fun `미종결 본문과 인증 없는 요청을 저장하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val id = TestTsid.of("invalid-callback-http")
        val body = capture(fixture.userId, fixture.noteId, id)
        given().header("X-Internal-Token", "test-internal-token")
            .body(meetingAnalysisResponse(mapper, body, false).toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(400)
        given().body(meetingAnalysisResponse(mapper, body, true).toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(401)
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }
}

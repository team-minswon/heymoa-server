package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.meetingAnalysisResponse
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MeetingAnalysisResultBoundaryApiTest(
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
) : AbstractApiTest() {
    @Test
    fun `TSID 범위를 초과한 실행 식별자는 저장 전에 거부합니다`() {
        val f = fixtures.memberWithNote()
        val id = TSID.Factory.getTsid().toString()
        val callback = meetingAnalysisResponse(mapper, capture(f.userId, f.noteId, id), true)
        val invalid = "ZZZZZZZZZZZZZ"
        assertThat(TSID.isValid(invalid)).isFalse()
        callback.put("runId", invalid)
        given().header("X-Internal-Token", "test-internal-token").body(callback.toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(400)
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }

    @Test
    fun `알 수 없는 평가 축과 모순된 평가 불가 본문은 저장 전에 거부합니다`() {
        val f = fixtures.memberWithNote()
        val id = TSID.Factory.getTsid().toString()
        val callback = meetingAnalysisResponse(mapper, capture(f.userId, f.noteId, id), true)
        callback.put("runId", TSID.Factory.getTsid().toString())
        val evaluation = callback["regions"][1] as ObjectNode
        evaluation.remove("error")
        evaluation.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
        evaluation.putObject("result").apply {
            put("scope", "합성 범위")
            put("criteria", "합성 기준")
            put("unavailableReason", " ")
            putArray("observations").addObject().apply {
                put("axis", "UNRECOGNIZED_AXIS")
                put("observation", "합성 관찰")
                put("suggestion", "합성 제안")
                putArray("proposals")
                putArray("citations")
            }
        }
        given().header("X-Internal-Token", "test-internal-token").body(callback.toString())
            .post("/internal/v1/callbacks/meeting-analyses/$id").then().statusCode(400)
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(requests.findById(id)?.callbackBody).isNull()
    }
}

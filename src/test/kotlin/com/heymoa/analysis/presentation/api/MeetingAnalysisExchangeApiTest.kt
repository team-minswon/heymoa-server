package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.RecordMeetingAnalysisResponseHandler
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.ObjectMapper

class MeetingAnalysisExchangeApiTest(
    private val requests: MeetingAnalysisRequestRepository,
    private val record: RecordMeetingAnalysisResponseHandler,
    private val responseReader: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    private val mapper: ObjectMapper,
) : AbstractApiTest() {
    @ParameterizedTest
    @ValueSource(strings = ["empty-meeting", "proposals-meeting", "unknown-order"])
    fun `AI 실제 route와 PG가 생성한 callback을 수정 없이 저장합니다`(name: String) {
        val requestBody = resource("$name.request.json")
        val callbackBody = resource("$name.callback.json")
        val receipt = mapper.readTree(resource("$name.receipt.json"))
        val request = mapper.readTree(requestBody)
        val requestId = request["requestId"].stringValue()
        val noteId = request["inputs"]["noteId"].stringValue()
        val projectId = request["inputs"]["projectId"].stringValue()
        val fixture = fixtures.memberWithNote()
        // 교환한 본문의 ID 자체가 검증 대상이므로, ID를 바꾸지 않고 합성 소속 행을 복원합니다.
        jdbc.update(
            "INSERT INTO projects(id, workspace_id, name, created_at, updated_at) VALUES (?, ?, ?, now(), now())",
            projectId,
            fixture.workspaceId,
            "계약 교환 합성 프로젝트",
        )
        jdbc.update(
            "INSERT INTO notes(id, project_id, title, meeting_status, audio_retained, created_at, updated_at) " +
                "VALUES (?, ?, ?, 'ENDED', false, now(), now())",
            noteId,
            projectId,
            "계약 교환 합성 회의",
        )
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, fixture.userId, requestBody))
        repeat(2) {
            given().header("X-Internal-Token", "test-internal-token").body(callbackBody)
                .post("/internal/v1/callbacks/meeting-analyses/$requestId").then().statusCode(204)
        }
        record(requestId, responseReader.received(requestId, receipt.toString()).toReceipt())
        val stored = requireNotNull(requests.findById(requestId))
        assertThat(stored.requestBody).isEqualTo(requestBody)
        assertThat(stored.callbackBody).isEqualTo(callbackBody)
        assertThat(stored.inputVersion).isEqualTo(receipt["inputVersion"].stringValue())
        assertThat(stored.runId).isEqualTo(receipt["runId"].stringValue())
    }

    private fun resource(name: String): String = requireNotNull(
        javaClass.getResourceAsStream("/contracts/meeting-analysis/$name"),
    ).bufferedReader().use { it.readText() }
}

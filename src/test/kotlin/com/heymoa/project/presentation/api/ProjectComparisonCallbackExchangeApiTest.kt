package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.application.RecordProjectAnalysisResponseHandler
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.ProjectComparisonAnalysisApiRequest
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class ProjectComparisonCallbackExchangeApiTest(
    private val requests: ProjectAnalysisRequestRepository,
    private val record: RecordProjectAnalysisResponseHandler,
    private val receipts: ProjectAnalysisResponseReader,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val jdbc: JdbcTemplate,
) : AbstractApiTest() {
    @ParameterizedTest
    @ValueSource(strings = ["project-ready-comparison-exchange", "project-revision-comparison-exchange"])
    fun `실제 성공 비교 원문은 과거 요청에만 보관하고 승인 지식에 반영하지 않습니다`(exchange: String) {
        fun fixture(name: String) = requireNotNull(javaClass.getResource("/fixtures/$exchange/$name.json")).readText()
        val body = fixture("request")
        val input = mapper.readValue(body, ProjectComparisonAnalysisApiRequest::class.java)
        val project = input.inputs.project
        val review = input.inputs.meeting["reviewSnapshot"]
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        jdbc.update(
            "INSERT INTO projects(id, workspace_id, name, description, description_revision, " +
                "approval_version, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, now(), now())",
            project.projectId,
            workspace.id,
            "합성 성공 비교",
            project.description,
            project.descriptionRevision,
            project.approvalVersion,
        )
        jdbc.update(
            "INSERT INTO notes(id, project_id, title, meeting_status, meeting_started_by_user_id, meeting_ended_at, " +
                "audio_retained, created_at, updated_at) VALUES (?, ?, ?, 'ENDED', ?, now(), false, now(), now())",
            input.inputs.meeting["noteId"].textValue(),
            project.projectId,
            "비교 교환 회의",
            user.id,
        )
        jdbc.update(
            "INSERT INTO meeting_reviews(id, note_id, revision, created_at, updated_at) VALUES (?, ?, ?, now(), now())",
            review["id"].textValue(),
            input.inputs.meeting["noteId"].textValue(),
            review["revision"].longValue(),
        )
        fun save(id: String, raw: String) = requests.save(
            ProjectAnalysisRequest.create(
                id, project.projectId, requireNotNull(user.id), ProjectAnalysisPurpose.COMPARISON,
                project.descriptionRevision, project.approvalVersion, raw,
                input.inputs.meeting["noteId"].textValue(), review["id"].textValue(), review["revision"].longValue(),
            ),
        )
        save(input.requestId, body)
        val callback = fixture("callback")
        val original = mapper.readTree(callback) as ObjectNode
        val targetRevision = original["result"]["updates"][0]["target"]["revision"].longValue()
        val invalid = listOf(
            original.deepCopy().apply {
                (get("result")["updates"][0]["target"] as ObjectNode)
                    .put("revision", if (targetRevision == 1L) 2L else 1L)
            },
            original.deepCopy().apply { (get("result")["relations"][0]["source"] as ObjectNode).put("revision", 2) },
            original.deepCopy().apply {
                (get("result")["relations"][0] as ObjectNode).putArray("approvedEvidence").add(input.requestId)
            },
            original.deepCopy().apply {
                (get("result")["updates"][0]["support"][0] as ObjectNode).putArray("citations").add(input.requestId)
            },
        )
        invalid.forEach {
            given().header("X-Internal-Token", "test-internal-token").body(it.toString())
                .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(400)
            assertThat(requests.findById(input.requestId)?.runId).isNull()
            assertThat(requests.findById(input.requestId)?.callbackBody).isNull()
        }
        val excludedId = io.hypersistence.tsid.TSID.Factory.getTsid().toString()
        val excludedInput = (mapper.readTree(body) as ObjectNode).put("requestId", excludedId)
        (excludedInput["inputs"]["meeting"]["reviewSnapshot"]["items"][0] as ObjectNode).put("included", false)
        save(excludedId, excludedInput.toString())
        given().header("X-Internal-Token", "test-internal-token")
            .body(original.deepCopy().put("requestId", excludedId).toString())
            .post("/internal/v1/callbacks/project-analyses/$excludedId").then().statusCode(400)
        assertThat(requests.findById(excludedId)?.callbackBody).isNull()
        // 항목의 기존 인용에 없더라도 보관된 회의 입력에 있는 전사는 참조할 수 있습니다.
        val extendedId = io.hypersistence.tsid.TSID.Factory.getTsid().toString()
        val secondSegmentId = io.hypersistence.tsid.TSID.Factory.getTsid().toString()
        val extendedInput = (mapper.readTree(body) as ObjectNode).put("requestId", extendedId)
        val utterances = extendedInput["inputs"]["meeting"]["utterances"] as
            com.fasterxml.jackson.databind.node.ArrayNode
        utterances.add((utterances[0] as ObjectNode).deepCopy().put("id", secondSegmentId))
        save(extendedId, extendedInput.toString())
        val extendedCallback = original.deepCopy().put("requestId", extendedId)
            .put("runId", io.hypersistence.tsid.TSID.Factory.getTsid().toString())
        (extendedCallback["result"]["relations"][0] as ObjectNode)
            .putArray("citations").add(secondSegmentId)
        (extendedCallback["result"]["updates"][0]["support"][0] as ObjectNode)
            .putArray("citations").add(secondSegmentId)
        given().header("X-Internal-Token", "test-internal-token").body(extendedCallback.toString())
            .post("/internal/v1/callbacks/project-analyses/$extendedId").then().statusCode(204)
        assertThat(requests.findById(extendedId)?.callbackBody).isEqualTo(extendedCallback.toString())
        // 현재 판이 변해도 원본은 저장 요청의 판으로만 검증합니다.
        jdbc.update("UPDATE projects SET description_revision=description_revision+1 WHERE id=?", project.projectId)
        val before = approvedCounts(project.projectId)
        val responses = List(2) {
            given().header("X-Internal-Token", "test-internal-token").body(callback)
                .post("/internal/v1/callbacks/project-analyses/${input.requestId}")
                .then().statusCode(204).body(org.hamcrest.Matchers.emptyString()).extract().response()
        }
        for (name in listOf("receipt", "terminal-receipt")) {
            record(input.requestId, receipts.read(fixture(name)))
        }
        val conflict = original.deepCopy().put("resultVersion", input.requestId)
        given().header("X-Internal-Token", "test-internal-token").body(conflict.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(409)
        val stored = requireNotNull(requests.findById(input.requestId))
        assertThat(stored.requestBody).isEqualTo(body)
        assertThat(stored.callbackBody).isEqualTo(callback)
        assertThat(approvedCounts(project.projectId)).isEqualTo(before)
        val approvalVersion = jdbc.queryForObject(
            "SELECT approval_version FROM projects WHERE id=?",
            Long::class.java,
            project.projectId,
        )
        assertThat(approvalVersion).isEqualTo(project.approvalVersion)
        val summaryCount = jdbc.queryForObject(
            "SELECT count(*) FROM project_concept_summaries WHERE project_id=?",
            Long::class.java,
            project.projectId,
        )
        assertThat(summaryCount).isZero()
        val exportEnv = if (exchange == "project-revision-comparison-exchange") {
            "APP462_REVISION_CALLBACK_EXPORT_DIR"
        } else {
            "APP462_READY_CALLBACK_EXPORT_DIR"
        }
        System.getenv(exportEnv)?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            Files.writeString(root.resolve("callback.json"), callback)
            Files.writeString(
                root.resolve("server-receipt.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    mapOf(
                        "requestId" to input.requestId,
                        "projectId" to project.projectId,
                        "runId" to stored.runId,
                        "inputVersion" to stored.inputVersion,
                        "storedRequestBody" to stored.requestBody,
                        "approvedReferences" to project.items.map { it.reference },
                        "storedCallbackBody" to stored.callbackBody,
                        "responses" to responses.map { mapOf("status" to it.statusCode, "body" to it.asString()) },
                        "approvalVersion" to project.approvalVersion,
                        "approvedCounts" to before,
                        "callbackSha256" to MessageDigest.getInstance("SHA-256")
                            .digest(callback.toByteArray()).joinToString("") { "%02x".format(it) },
                        "scope" to "실제 PG export의 보관 요청을 복원하여 HTTP 수신 경계를 검증했습니다. 승인 적용은 수행하지 않습니다.",
                    ),
                ),
            )
        }
    }

    private fun approvedCounts(projectId: String) = listOf("items", "relations", "evidence").associateWith {
        jdbc.queryForObject(
            "SELECT count(*) FROM approved_knowledge_$it WHERE project_id=?",
            Long::class.java,
            projectId,
        )
    }
}

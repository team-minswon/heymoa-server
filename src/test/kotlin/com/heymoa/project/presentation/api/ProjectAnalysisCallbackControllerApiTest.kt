package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.application.ProjectConceptSummaryQueryDao
import com.heymoa.project.application.ProjectConceptSummaryRepository
import com.heymoa.project.application.RecordProjectAnalysisResponseHandler
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.domain.ProjectConceptSummary
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.ProjectComparisonAnalysisApiRequest
import com.heymoa.project.infra.ai.ProjectSummaryAnalysisApiRequest
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class ProjectAnalysisCallbackControllerApiTest(
    private val record: RecordProjectAnalysisResponseHandler,
    private val receipts: ProjectAnalysisResponseReader,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val summaryViews: ProjectConceptSummaryQueryDao,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val jdbc: JdbcTemplate,
) : AbstractApiTest() {
    @Test
    fun `TSID 범위를 넘는 callback 경로는 저장 조회 전에 거부합니다`() {
        val body = requireNotNull(
            javaClass.getResource("/fixtures/project-comparison-exchange/callback.json"),
        ).readText()
        given().header("X-Internal-Token", "test-internal-token").body(body)
            .post("/internal/v1/callbacks/project-analyses/ZZZZZZZZZZZZZ").then().statusCode(400)
    }

    @Test
    fun `실제 비교 준비 실패 원문을 보관하고 늦은 접수 응답과 재전달에도 요약을 유지합니다`() {
        fun fixture(name: String) = requireNotNull(
            javaClass.getResource("/fixtures/project-comparison-exchange/$name.json"),
        ).readText()
        val body = fixture("request")
        val input = mapper.readValue(body, ProjectComparisonAnalysisApiRequest::class.java)
        val project = input.inputs.project
        val review = input.inputs.meeting["reviewSnapshot"]
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        jdbc.update(
            """
            INSERT INTO projects (id, workspace_id, name, description, description_revision, approval_version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, now(), now())
            """.trimIndent(),
            project.projectId,
            workspace.id,
            "합성 비교 프로젝트",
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
        requests.save(
            ProjectAnalysisRequest.create(
                input.requestId, project.projectId, requireNotNull(user.id),
                ProjectAnalysisPurpose.COMPARISON, project.descriptionRevision, project.approvalVersion, body,
                input.inputs.meeting["noteId"].textValue(), review["id"].textValue(), review["revision"].longValue(),
            ),
        )
        requests.save(
            ProjectAnalysisRequest.create(
                "0RJATGCFKFR6Z",
                project.projectId,
                requireNotNull(user.id),
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                project.descriptionRevision,
                project.approvalVersion,
                "{}",
            ),
        )
        summaries.save(ProjectConceptSummary.create(project.projectId).apply { begin("0RJATGCFKFR6Z") })
        val callback = fixture("callback")
        val invalid = mapper.readTree(callback).deepCopy<ObjectNode>().put("outcome", "SUCCEEDED")
        given().header("X-Internal-Token", "test-internal-token").body(invalid.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(400)
        val wrongNote = mapper.readTree(callback).deepCopy<ObjectNode>().put("noteId", "0RJATGCAYH87H")
        given().header("X-Internal-Token", "test-internal-token").body(wrongNote.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(409)
        assertThat(requests.findById(input.requestId)?.runId).isNull()
        assertThat(requests.findById(input.requestId)?.callbackBody).isNull()
        val responses = List(2) {
            given().header("X-Internal-Token", "test-internal-token").body(callback)
                .post("/internal/v1/callbacks/project-analyses/${input.requestId}")
                .then().statusCode(204).body(org.hamcrest.Matchers.emptyString()).extract().response()
        }
        for (receipt in listOf("receipt", "terminal-receipt")) {
            record(
                input.requestId,
                receipts.read(fixture(receipt)),
            )
        }
        val conflict = mapper.readTree(callback).deepCopy<ObjectNode>().put("inputVersion", "different-input")
        given().header("X-Internal-Token", "test-internal-token").body(conflict.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(409)
        val stored = requireNotNull(requests.findById(input.requestId))
        assertThat(stored.requestBody).isEqualTo(body)
        assertThat(stored.callbackBody).isEqualTo(callback)
        assertThat(mapper.readTree(stored.callbackBody)["error"]["code"].textValue()).isEqualTo("NOT_READY")
        assertThat(summaryViews.find(project.projectId)?.generation)
            .isEqualTo(ProjectSummaryGeneration("0RJATGCFKFR6Z", project.descriptionRevision, project.approvalVersion))
        assertThat(
            summaries.findByProjectId(project.projectId)?.status,
        ).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
        assertThat(
            jdbc.queryForObject(
                "select approval_version from projects where id=?",
                Long::class.java,
                project.projectId,
            ),
        ).isEqualTo(project.approvalVersion)
        System.getenv("APP462_COMPARISON_CALLBACK_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            Files.writeString(root.resolve("callback.json"), callback)
            Files.writeString(
                root.resolve("server-receipt.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    mapOf(
                        "requestId" to input.requestId,
                        "storedCallbackBody" to stored.callbackBody,
                        "responses" to responses.map { mapOf("status" to it.statusCode, "body" to it.asString()) },
                        "summaryUnchanged" to true,
                        "approvalVersion" to project.approvalVersion,
                    ),
                ),
            )
        }
    }

    @Test
    fun `실제 AI 교환 callback을 HTTP로 재전달해도 원본과 성공 결과를 보존합니다`() {
        fun fixture(name: String) =
            requireNotNull(javaClass.getResource("/fixtures/project-summary-exchange/$name.json")).readText()
        val body = fixture("request")
        val input = mapper.readValue(body, ProjectSummaryAnalysisApiRequest::class.java)
        val project = input.inputs.project
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        fixtures.member(workspace, user)
        jdbc.update(
            """
            INSERT INTO projects (id, workspace_id, name, description, description_revision, approval_version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, now(), now())
            """.trimIndent(),
            project.projectId,
            workspace.id,
            "합성 교환 프로젝트",
            project.description,
            project.descriptionRevision,
            project.approvalVersion,
        )
        requests.save(
            ProjectAnalysisRequest.create(
                input.requestId,
                project.projectId,
                requireNotNull(user.id),
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                project.descriptionRevision,
                project.approvalVersion,
                body,
            ),
        )
        summaries.save(
            ProjectConceptSummary.create(project.projectId).apply {
                begin(input.requestId)
            },
        )
        record(
            input.requestId,
            receipts.read(fixture("receipt")),
        )
        val callback = fixture("callback")
        val invalid = mapper.readTree(callback).deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()
        (invalid["result"]["statements"][0]["sources"][0] as com.fasterxml.jackson.databind.node.ObjectNode)
            .put("revision", 2)
        given().header("X-Internal-Token", "test-internal-token").body(invalid.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(400)
        assertThat(requests.findById(input.requestId)?.callbackBody).isNull()
        assertThat(
            summaries.findByProjectId(project.projectId)?.status,
        ).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
        val responses = List(2) {
            given().header("X-Internal-Token", "test-internal-token").body(callback)
                .post("/internal/v1/callbacks/project-analyses/${input.requestId}")
                .then().statusCode(204).body(org.hamcrest.Matchers.emptyString()).extract().response()
        }
        record(
            input.requestId,
            receipts.read(fixture("terminal-receipt")),
        )
        assertThat(requests.findById(input.requestId)?.requestBody).isEqualTo(body)
        assertThat(requests.findById(input.requestId)?.callbackBody).isEqualTo(callback)
        val stored = summaryViews.find(project.projectId)
        assertThat(stored?.status).isEqualTo(ProjectConceptSummaryStatus.SUCCEEDED)
        assertThat(stored?.lastSuccess?.resultVersion).isEqualTo("0RJATYBKBNZWN")
        assertThat(stored?.lastSuccess?.summary?.statements?.single()?.sources?.single()?.revision).isEqualTo(1L)
        val conflict = mapper.readTree(callback).deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()
            .put("inputVersion", "different-input")
        given().header("X-Internal-Token", "test-internal-token").body(conflict.toString())
            .post("/internal/v1/callbacks/project-analyses/${input.requestId}").then().statusCode(409)
        assertThat(requests.findById(input.requestId)?.callbackBody).isEqualTo(callback)
        System.getenv("APP462_SUMMARY_CALLBACK_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            Files.writeString(root.resolve("callback.json"), callback)
            Files.writeString(
                root.resolve("server-receipt.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    mapOf(
                        "path" to "/internal/v1/callbacks/project-analyses/${input.requestId}",
                        "callbackSha256" to MessageDigest.getInstance("SHA-256")
                            .digest(callback.toByteArray()).joinToString("") { "%02x".format(it) },
                        "responses" to responses.map { mapOf("status" to it.statusCode, "body" to it.asString()) },
                        "storedRequestBody" to requests.findById(input.requestId)?.requestBody,
                        "storedCallbackBody" to requests.findById(input.requestId)?.callbackBody,
                        "summaryStatus" to stored?.status,
                        "lastSuccess" to stored?.lastSuccess,
                    ),
                ),
            )
        }
    }
}

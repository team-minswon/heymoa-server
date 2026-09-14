package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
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
            javaClass.getResource("/fixtures/project-summary-exchange/callback.json"),
        ).readText()
        given().header("X-Internal-Token", "test-internal-token").body(body)
            .post("/internal/v1/callbacks/project-analyses/ZZZZZZZZZZZZZ").then().statusCode(400)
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
            receipts.read(input.requestId, fixture("receipt")),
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
            receipts.read(input.requestId, fixture("terminal-receipt")),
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

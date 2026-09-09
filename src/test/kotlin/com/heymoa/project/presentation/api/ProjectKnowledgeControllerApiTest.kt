package com.heymoa.project.presentation.api

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.project.application.ApprovedKnowledgeRepository
import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.application.ProjectConceptSummaryRepository
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.ProjectSummaryStatementRepository
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.domain.ProjectConceptSummary
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType
import com.heymoa.project.domain.ProjectSummaryStatement
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import io.restassured.filter.Filter
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class ProjectKnowledgeControllerApiTest(
    private val fixtures: Fixtures,
    private val projects: ProjectRepository,
    private val knowledge: ApprovedKnowledgeRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val statements: ProjectSummaryStatementRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactions: PlatformTransactionManager,
) : AbstractApiTest() {
    @Test
    fun `TSID 범위를 넘는 경로와 조회 식별자는 요청 경계에서 거부합니다`() {
        val f = fixtures.memberWithNote()
        val invalid = "ZZZZZZZZZZZZZ"
        assertThat(TSID.isValid(invalid)).isFalse()
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId)
            .get("/internal/v1/projects/$invalid/knowledge/items").then().statusCode(400)
        for (parameter in listOf("workspaceId", "requestedBy", "afterItemId")) {
            val query = mutableMapOf("workspaceId" to f.workspaceId, "requestedBy" to f.userId)
            query[parameter] = invalid
            given().header("X-Internal-Token", "test-internal-token").queryParams(query)
                .get("/internal/v1/projects/${f.projectId}/knowledge/items").then().statusCode(400)
        }
    }

    @Test
    fun `목록은 같은 승인 판으로 이어 읽고 변경된 판과 외부 cursor를 거부합니다`() {
        val f = fixtures.memberWithNote()
        val items = (1..3).map {
            knowledge.saveItem(
                ApprovedKnowledgeItem.create(
                    f.projectId,
                    ProposalKind.DECISION,
                    "승인 $it",
                    current =
                    it != 3,
                ),
            )
        }.sortedBy { it.id }
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val path = "/internal/v1/projects/${f.projectId}/knowledge/items"
        val first = given().filter(export("list-first")).header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "limit", 1).get(path)
            .then().statusCode(200).body("data.approvalVersion", equalTo(1)).body("data.hasMore", equalTo(true))
            .body("data.items[0].reference.type", equalTo("APPROVED"))
            .extract().path<String>("data.nextAfterId")
        assertThat(first).isEqualTo(items[0].id)
        given().filter(export("list-next")).header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                f.workspaceId,
                "requestedBy",
                f.userId,
                "afterItemId",
                first,
                "approvalVersion",
                1,
            )
            .get(path).then().statusCode(200).body("data.items.size()", equalTo(1)).body("data.hasMore", equalTo(false))
            .body("data.nextAfterId", nullValue())
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "currentOnly", false)
            .get(path).then().statusCode(200).body("data.items.size()", equalTo(3))
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                f.workspaceId,
                "requestedBy",
                f.userId,
                "afterItemId",
                TSID.Factory.getTsid().toString(),
                "approvalVersion",
                1,
            )
            .get(path).then().statusCode(400)
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(1)
        }
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                f.workspaceId,
                "requestedBy",
                f.userId,
                "afterItemId",
                first,
                "approvalVersion",
                1,
            )
            .get(path).then().statusCode(409).body("error.code", equalTo("PROJECT_KNOWLEDGE_CONFLICT"))
    }

    @Test
    fun `상세 관계와 근거는 서로 독립된 전체 집합에서 이어 읽습니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val proof = (1..3).map { sequence ->
            val segment = segments.save(
                TranscriptSegment.create(
                    requireNotNull(session.id),
                    f.noteId,
                    sequence.toLong(),
                    "근거 $sequence",
                    0,
                    100,
                ),
            )
            knowledge.saveEvidence(
                ApprovedKnowledgeEvidence.create(
                    f.projectId,
                    approval.id,
                    f.noteId,
                    requireNotNull(segment.id),
                    segment.text,
                ),
            )
        }.sortedBy { it.id }
        val item = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.DECISION,
                "승인",
                evidenceIds = listOf(requireNotNull(proof[0].id)),
            ),
        )
        val target = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.INSIGHT, "연결 대상"))
        val relations = (1..2).map { i ->
            knowledge.saveRelation(
                ApprovedKnowledgeRelation.create(
                    f.projectId, approval.id,
                    KnowledgeReference(
                        requireNotNull(item.id),
                        1,
                    ),
                    KnowledgeReference(requireNotNull(target.id), 1),
                    "NEW_KIND", "당시 이름", 4, "관계 이유", "승인 조건", current = i == 1,
                    evidenceIds = listOf(
                        requireNotNull(proof[i].id),
                    ),
                ),
            )
        }.sortedBy { it.id }
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val path = "/internal/v1/projects/${f.projectId}/knowledge/items/${item.id}"
        given().filter(export("detail-first")).header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "relationLimit", 1, "evidenceLimit", 1)
            .get(path).then().statusCode(200).body("data.relations.hasMore", equalTo(true))
            .body("data.relations.items[0].conditions", equalTo("승인 조건"))
            .body("data.evidence.hasMore", equalTo(true)).body("data.evidence.nextAfterId", equalTo(proof[0].id))
        given().filter(export("detail-evidence-only")).header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1,
                "afterEvidenceId", proof[0].id, "relationLimit", 0,
            )
            .get(path).then().statusCode(200).body("data.relations", nullValue())
            .body("data.evidence.items.size()", equalTo(2)).body("data.evidence.hasMore", equalTo(false))
        given().filter(export("detail-relations-only")).header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1,
                "afterRelationId", relations[0].id, "evidenceLimit", 0,
            )
            .get(path).then().statusCode(200).body("data.evidence", nullValue())
            .body("data.relations.items[0].id", equalTo(relations[1].id)).body("data.relations.hasMore", equalTo(false))
            .body("data.relations.items[0].current", equalTo(false))
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                f.workspaceId,
                "requestedBy",
                f.userId,
                "approvalVersion",
                1,
                "afterRelationId",
                proof[0].id,
            )
            .get(path).then().statusCode(400)
        val other = fixtures.memberWithNote()
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", other.workspaceId, "requestedBy", other.userId)
            .get(path).then().statusCode(404)
    }

    @Test
    fun `요약은 생성과 실패 중에도 이전 성공의 출처와 오래됨을 보존합니다`() {
        val f = fixtures.memberWithNote()
        val path = "/internal/v1/projects/${f.projectId}/knowledge/concept-summary"
        fun get(exportName: String? = null) =
            given().filter(export(exportName)).header("X-Internal-Token", "test-internal-token")
                .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId).get(path).then().statusCode(200)
        get().body("data.status", equalTo("NOT_REQUESTED")).body("data.stale", nullValue())
        assertThat(summaries.findByProjectId(f.projectId)).isNull()
        val first = TSID.Factory.getTsid().toString()
        val second = TSID.Factory.getTsid().toString()
        val resultVersion = TSID.Factory.getTsid().toString()
        fun request(id: String, descriptionRevision: Long) = requests.save(
            ProjectAnalysisRequest.create(
                id,
                f.projectId,
                f.userId,
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                descriptionRevision,
                0,
                "{}",
            ),
        )
        TransactionTemplate(transactions).executeWithoutResult {
            projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)
            request(first, 0).bindExecution(
                ProjectAnalysisExecution(
                    first,
                    TSID.Factory.getTsid().toString(),
                    f.projectId,
                    "actual-input",
                    ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                    null,
                    null,
                ),
            )
            statements.saveAll(
                listOf(
                    ProjectSummaryStatement.of(
                        first,
                        ProjectSummaryContent.Statement(
                            ProjectSummarySection.PURPOSE_SCOPE,
                            "목적",
                            "프로젝트 설명",
                            listOf(
                                ProjectSummaryContent.Source(
                                    ProjectSummarySourceType.DESCRIPTION,
                                    0,
                                    null,
                                    emptyList(),
                                ),
                            ),
                        ),
                    ),
                ),
            )
            summaries.save(
                ProjectConceptSummary.create(f.projectId).apply {
                    begin(first)
                    succeed(first, resultVersion, "승인 원본 기준")
                },
            )
        }
        get().body("data.stale", equalTo(false)).body("data.result.resultVersion", equalTo(resultVersion))
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).update("프로젝트", "바뀐 설명")
            request(second, 1)
            requireNotNull(summaries.findByProjectId(f.projectId)).begin(second)
        }
        get().body("data.status", equalTo("GENERATING")).body("data.descriptionRevision", equalTo(1))
            .body("data.generation.descriptionRevision", equalTo(1)).body("data.result.descriptionRevision", equalTo(0))
            .body("data.stale", equalTo(true))
        TransactionTemplate(transactions).executeWithoutResult {
            projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)
            requireNotNull(summaries.findByProjectId(f.projectId)).apply {
                succeed(first, resultVersion, "승인 원본 기준")
                fail(second, "MODEL_FAILED")
            }
        }
        get(
            "summary-failed",
        ).body("data.status", equalTo("FAILED")).body("data.generation.errorCode", equalTo("MODEL_FAILED"))
            .body("data.result.resultVersion", equalTo(resultVersion)).body("data.stale", equalTo(true))
        val third = TSID.Factory.getTsid().toString()
        TransactionTemplate(transactions).executeWithoutResult {
            projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)
            request(third, 1)
            requireNotNull(summaries.findByProjectId(f.projectId)).apply {
                begin(third)
                unavailable(third, "근거 부족")
            }
        }
        get().body("data.status", equalTo("UNAVAILABLE")).body("data.generation.unavailableReason", equalTo("근거 부족"))
            .body("data.result.resultVersion", equalTo(resultVersion))
        val other = fixtures.memberWithNote()
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", other.userId).get(path).then().statusCode(404)
    }

    private fun export(name: String?): Filter = Filter { request, response, context ->
        val actual = context.next(request, response)
        val directory = System.getenv("APP462_KNOWLEDGE_EXPORT_DIR")
        if (name != null && directory != null) {
            val root = Files.createDirectories(Path.of(directory))
            val uri = URI(request.uri)
            val metadata = mapOf(
                "method" to request.method,
                "path" to uri.path,
                "query" to request.queryParams,
                "rawQuery" to uri.rawQuery,
                "status" to actual.statusCode,
            )
            Files.writeString(
                root.resolve("$name.request.json"),
                jacksonObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(metadata),
            )
            Files.write(root.resolve("$name.response.json"), actual.asByteArray())
        }
        actual
    }

    @Test
    fun `관계 확장은 홉 수만큼 넓히고 상한을 넘으면 잘림과 멈춘 홉을 싣습니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val chain = (1..3).map {
            knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "명제 $it"))
        }
        val firstRelation = requireNotNull(fixtures.approvedRelation(f.projectId, approval.id, chain[0], chain[1]).id)
        val secondRelation =
            requireNotNull(fixtures.approvedRelation(f.projectId, approval.id, chain[1], chain[2], "BLOCKS").id)
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val path = "/internal/v1/projects/${f.projectId}/knowledge/relations"
        val start = requireNotNull(chain[0].id)

        val oneHopItemIds = given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1)
            .queryParams("itemId", start, "hops", 1, "limit", 50)
            .get(path).then().statusCode(200)
            .body("data.approvalVersion", equalTo(1))
            .body("data.truncated", equalTo(false))
            .body("data.truncatedAtHop", nullValue())
            .body("data.relations.size()", equalTo(1))
            .body("data.relations[0].hop", equalTo(1))
            .body("data.relations[0].id", equalTo(firstRelation))
            .extract().path<List<String>>("data.items.reference.itemId")
        assertThat(oneHopItemIds).containsExactlyInAnyOrder(start, requireNotNull(chain[1].id))

        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1)
            .queryParams("itemId", start, "hops", 2, "limit", 50)
            .get(path).then().statusCode(200)
            .body("data.relations.size()", equalTo(2))
            .body("data.relations.find { it.id == '$firstRelation' }.hop", equalTo(1))
            .body("data.relations.find { it.id == '$secondRelation' }.hop", equalTo(2))
            .body("data.items.size()", equalTo(3))
            // 근거는 이 조회가 싣지 않는다. 필요하면 항목 상세가 낸다.
            .body("data.relations[0].evidence", nullValue())
            .body("data.items[0].evidence", nullValue())

        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1)
            .queryParams("itemId", start, "hops", 2, "limit", 1)
            .get(path).then().statusCode(200)
            .body("data.relations.size()", equalTo(1))
            .body("data.truncated", equalTo(true))
            .body("data.truncatedAtHop", equalTo(2))
    }

    @Test
    fun `관계 확장은 방향으로 거르고 판이 바뀌거나 남의 항목이 섞이면 전부 거절합니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val cause = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "cause"))
        val effect = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "effect"))
        fixtures.approvedRelation(f.projectId, approval.id, cause, effect)
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val path = "/internal/v1/projects/${f.projectId}/knowledge/relations"
        val causeId = requireNotNull(cause.id)
        val effectId = requireNotNull(effect.id)

        // queryParams 를 두 번 부르면 값이 덮이지 않고 같은 이름으로 둘 다 실린다. 매번 새로 만든다.
        fun query(vararg overrides: Pair<String, Any>) = mapOf(
            "workspaceId" to f.workspaceId,
            "requestedBy" to f.userId,
            "approvalVersion" to 1,
            "itemId" to causeId,
            "hops" to 1,
            "limit" to 50,
        ) + overrides

        fun call(vararg overrides: Pair<String, Any>) =
            given().header("X-Internal-Token", "test-internal-token").queryParams(query(*overrides)).get(path).then()

        call("itemId" to effectId, "direction" to "OUTGOING")
            .statusCode(200).body("data.relations.size()", equalTo(0))
        call("itemId" to effectId, "direction" to "INCOMING")
            .statusCode(200).body("data.relations.size()", equalTo(1))
        call("itemId" to effectId, "kind" to "NOT_THERE")
            .statusCode(200).body("data.relations.size()", equalTo(0))

        // 하나만 이 프로젝트 밖이어도 부분 성공이 아니다.
        call("itemId" to listOf(causeId, TSID.Factory.getTsid().toString())).statusCode(404)

        // 설정 상한을 넘는 홉은 형식 오류와 같은 400 이고 새 오류 코드가 없다.
        call("hops" to 99).statusCode(400).body("error.code", equalTo("BAD_REQUEST"))
        call("hops" to 0).statusCode(400)
        call("itemId" to listOf(causeId, causeId)).statusCode(400)
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams("workspaceId", f.workspaceId, "requestedBy", f.userId, "approvalVersion", 1)
            .queryParams("hops", 1, "limit", 50)
            .get(path).then().statusCode(400)

        call("approvalVersion" to 0).statusCode(409).body("error.code", equalTo("PROJECT_KNOWLEDGE_CONFLICT"))
        // 인자가 틀렸으면 판보다 먼저 답한다. 형식 오류가 이미 조회 앞에서 400 이라 같은 자리에 둔다.
        call("approvalVersion" to 0, "hops" to 99).statusCode(400).body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `관계 확장은 순환에서 멈추고 지난 관계는 요청할 때만 냅니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val ring = (1..3).map {
            knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "고리 $it"))
        }
        // A → B → C → A. 홉을 크게 줘도 관계 셋에서 끝나야 한다.
        fixtures.approvedRelation(f.projectId, approval.id, ring[0], ring[1])
        fixtures.approvedRelation(f.projectId, approval.id, ring[1], ring[2])
        fixtures.approvedRelation(f.projectId, approval.id, ring[2], ring[0])
        val retired = fixtures.approvedRelation(f.projectId, approval.id, ring[0], ring[2], "RETIRED")
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        retireRelation(f.projectId, requireNotNull(retired.id))
        val path = "/internal/v1/projects/${f.projectId}/knowledge/relations"
        val base = mapOf(
            "workspaceId" to f.workspaceId,
            "requestedBy" to f.userId,
            "approvalVersion" to 1,
            "itemId" to requireNotNull(ring[0].id),
            "limit" to 50,
        )

        given().header("X-Internal-Token", "test-internal-token").queryParams(base + ("hops" to 3))
            .get(path).then().statusCode(200)
            .body("data.relations.size()", equalTo(3))
            .body("data.items.size()", equalTo(3))
            .body("data.truncated", equalTo(false))
        // 지난 관계는 기본으로 안 나오고 요청하면 나온다.
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(base + mapOf("hops" to 1, "currentOnly" to false))
            .get(path).then().statusCode(200).body("data.relations.size()", equalTo(3))
        given().header("X-Internal-Token", "test-internal-token").queryParams(base + ("hops" to 1))
            .get(path).then().statusCode(200).body("data.relations.size()", equalTo(2))

        // 예산 셋을 각각 넘긴다.
        given().header("X-Internal-Token", "test-internal-token").queryParams(base + ("hops" to 99))
            .get(path).then().statusCode(400)
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(base + mapOf("hops" to 1, "limit" to 9999))
            .get(path).then().statusCode(400)
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(base + mapOf("hops" to 1, "itemId" to (1..50).map { TSID.Factory.getTsid().toString() }))
            .get(path).then().statusCode(400)
    }

    /** 지난 판으로 밀어 둔 관계 하나. `currentOnly` 가 실제로 무엇을 거르는지 보려면 필요하다. */
    private fun retireRelation(projectId: String, relationId: String) =
        TransactionTemplate(transactions).executeWithoutResult {
            knowledge.findCurrentRelations(projectId).first { it.id == relationId }.retire()
        }
}

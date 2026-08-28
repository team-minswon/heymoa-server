package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerTest {
    @TempDir
    lateinit var tempDir: Path

    private val yamlMapper = ObjectMapper(YAMLFactory())

    private companion object {
        // restdocs-api-spec이 schema 이름을 못 찾으면 경로 + 해시로 지어낸다 (v1-workspaces-...-1055786918).
        private val GENERATED_SCHEMA_NAME = Regex(".*\\d{6,}$").toPattern()
    }

    @Test
    fun `전체 API 문서 fixture는 서로 다른 13자리 외부 식별자와 고정 시각을 제공한다`() {
        assertThat(
            listOf(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.PROJECT_ID,
                DocsFixtures.NOTE_ID,
                DocsFixtures.SESSION_ID,
                DocsFixtures.SEGMENT_ID,
            ),
        ).allSatisfy { id ->
            assertThat(id).hasSize(13).matches(DocsFixtures.TSID_PATTERN)
        }.doesNotHaveDuplicates()
        assertThat(DocsFixtures.OCCURRED_AT.toString()).isEqualTo("2026-07-14T01:02:03Z")
    }

    @Test
    fun `context apply schema는 여섯 delta oneOf와 operation discriminator를 고정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths: {}
            components: {schemas: {ApplyRunRequest: {type: object}}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val resolvedDelta = root.at("/components/schemas/ResolvedDelta")
        assertThat(resolvedDelta["oneOf"]).hasSize(6)
        assertThat(resolvedDelta.at("/discriminator/propertyName").asText()).isEqualTo("operation")
        assertThat(root.at("/components/schemas/ApplyRunRequest/additionalProperties").asBoolean()).isFalse()
        assertThat(root.at("/components/schemas/ApplyRunRequest/required").map(JsonNode::asText))
            .contains("contextFromSequence")
        assertThat(root.at("/components/schemas/ApplyRunRequest/properties/contextFromSequence/nullable").asBoolean())
            .isTrue()
        assertThat(root.at("/components/schemas/ApplyRunRequest/properties/deltas/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/ResolvedDelta")
        assertThat(root.at("/components/schemas/RenderedLine/properties/renderedTextHash/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/Sha256")
    }

    @Test
    fun `analysis 후보 원장과 callback 출처 pair를 공유 schema로 고정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /internal/v1/callbacks/analyses/{analysisId}:
                post:
                  requestBody:
                    content:
                      application/json:
                        schema: {${'$'}ref: '#/components/schemas/AnalysisResultCallback'}
                  responses: {'204': {description: '204'}}
            components:
              schemas:
                AnalysisResultCallback: {type: object}
                InternalNoteContextResponse:
                  type: object
                  properties:
                    data:
                      type: object
                      required: [candidateLedger]
                      properties: {candidateLedger: {type: object}}
                AnalysisItem:
                  type: object
                  properties:
                    sourceCandidates:
                      type: array
                      items: {type: object}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val schemas = yamlMapper.readTree(target.toFile()).at("/components/schemas")
        assertThat(schemas.at("/AnalysisSucceededCallback/required").map(JsonNode::asText))
            .contains("analysisId")
        assertThat(schemas.at("/AnalysisSucceededCallback/properties/analysisId/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/Tsid")
        assertThat(schemas.at("/AnalysisFailedCallback/required").map(JsonNode::asText))
            .contains("analysisId")
        assertThat(schemas.at("/AnalysisFailedCallback/properties/analysisId/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/Tsid")
        val ledgerEntry = schemas.path("AnalysisCandidateLedgerEntry")
        assertThat(ledgerEntry.path("required").map { it.asText() }).containsExactly(
            "candidateId",
            "revision",
            "kind",
            "status",
            "closeReason",
            "content",
            "evidenceLinks",
            "createdSequence",
            "lastEvidenceSequence",
            "aiSemanticRevisionCount",
        )
        assertThat(ledgerEntry.path("oneOf")).hasSize(3)
        assertThat(ledgerEntry.at("/oneOf/0/properties/status/enum").map(JsonNode::asText))
            .containsExactly("OPEN")
        assertThat(ledgerEntry.at("/oneOf/0/properties/closeReason/enum").map { it.isNull })
            .containsExactly(true)
        assertThat(ledgerEntry.at("/oneOf/1/properties/status/enum").map(JsonNode::asText))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/1/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RETRACTED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/kind/enum").map(JsonNode::asText))
            .containsExactly("QUESTION")
        assertThat(ledgerEntry.at("/oneOf/2/properties/status/enum").map(JsonNode::asText))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RESOLVED")
        assertThat(ledgerEntry.at("/properties/evidenceLinks").isObject).isTrue()
        assertThat(schemas.at("/AnalysisCandidateEvidenceLink/properties/role/enum").map { it.asText() })
            .containsExactly("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES")
        assertThat(ledgerEntry.at("/properties/closeReason/enum").map { it.asText() })
            .containsExactly("RETRACTED", "RESOLVED", "null")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/required").map { it.asText() },
        ).doesNotContain("candidateLedger")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/properties/candidateLedger/${'$'}ref").asText(),
        ).isEqualTo("#/components/schemas/AnalysisCandidateLedger")
        assertThat(schemas.at("/AnalysisItem/properties/sourceCandidates/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/CandidateRevisionReference")
        assertThat(schemas.at("/CandidateRevisionReference/properties/revision/minimum").asInt()).isEqualTo(1)
        assertThat(schemas.at("/MeetingItem/required").map { it.asText() }).doesNotContain("sourceCandidates")
    }

    @Test
    fun `context snapshot query와 snapshot run 응답을 교차 계약으로 고정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /internal/v1/notes/{noteId}/classification-snapshot:
                get:
                  operationId: getContextClassificationSnapshot
                  parameters:
                    - {name: afterSequence, in: query, schema: {type: string}}
                    - {name: toSequence, in: query, schema: {type: string}}
                    - {name: contextFromSequence, in: query, schema: {type: string}}
                  responses: {'200': {description: '200'}}
            components:
              schemas:
                ContextClassificationSnapshotResponse:
                  type: object
                  properties: {data: {type: object, properties: {contextWindow: {type: object}}}}
                ContextClassificationRunResponse:
                  type: object
                  properties: {data: {type: object, properties: {noteId: {type: string}}}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val parameters = root.at(
            "/paths/~1internal~1v1~1notes~1{noteId}~1classification-snapshot/get/parameters",
        ).associateBy { it.path("name").asText() }
        assertThat(parameters.keys).contains("afterSequence", "toSequence", "contextFromSequence")
        assertThat(parameters.getValue("afterSequence").at("/schema/type").asText()).isEqualTo("integer")
        assertThat(parameters.getValue("afterSequence").at("/schema/format").asText()).isEqualTo("int64")
        assertThat(parameters.getValue("afterSequence").at("/schema/minimum").asInt()).isZero()
        assertThat(parameters.getValue("toSequence").at("/schema/minimum").asInt()).isEqualTo(1)
        assertThat(parameters.getValue("contextFromSequence").at("/schema/minimum").asInt()).isEqualTo(1)

        val snapshotData = root.at("/components/schemas/ContextClassificationSnapshotResponse/properties/data")
        assertThat(snapshotData.path("required").map(JsonNode::asText)).containsExactly(
            "schemaVersion",
            "snapshotKey",
            "noteId",
            "meetingEnded",
            "maxSequence",
            "boundarySequence",
            "batch",
            "beforeSequence",
            "candidates",
        )
        assertThat(snapshotData.path("properties").fieldNames().asSequence().toList()).containsExactlyInAnyOrder(
            "schemaVersion",
            "snapshotKey",
            "noteId",
            "meetingEnded",
            "maxSequence",
            "boundarySequence",
            "batch",
            "beforeSequence",
            "candidates",
        )
        assertThat(snapshotData.at("/properties/boundarySequence/minimum").asInt()).isZero()

        val runData = root.at("/components/schemas/ContextClassificationRunResponse/properties/data")
        assertThat(runData.path("properties").fieldNames().asSequence().toList()).containsExactlyInAnyOrder(
            "runKey",
            "payloadHash",
            "conflictingPayloadHash",
            "status",
            "appliedOperationCount",
            "appliedSemanticUnitCount",
            "appliedAt",
        )
        assertThat(runData.path("required").map(JsonNode::asText)).containsExactlyInAnyOrder(
            "runKey",
            "payloadHash",
            "conflictingPayloadHash",
            "status",
            "appliedOperationCount",
            "appliedSemanticUnitCount",
            "appliedAt",
        )
        assertThat(runData.at("/properties/conflictingPayloadHash/nullable").asBoolean()).isTrue()
        assertThat(runData.at("/properties/appliedAt/nullable").asBoolean()).isTrue()
        assertThat(runData.at("/properties/status/enum").map(JsonNode::asText)).containsExactly(
            "IN_PROGRESS",
            "APPLIED",
            "PARTIAL_RECORDED",
            "REJECTED_OUTPUT",
        )
    }

    @Test
    fun `public context candidate schema는 required 필드와 상태 행렬을 고정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths: {}
            components:
              schemas:
                ContextCandidateSnapshotResponse:
                  type: object
                  properties: {data: {type: object}}
                ContextCandidateRevisionHistoryResponse:
                  type: object
                  properties: {data: {type: object}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val schemas = yamlMapper.readTree(target.toFile()).at("/components/schemas")
        val revision = schemas.path("ContextCandidateRevision")
        assertThat(revision.path("required").map(JsonNode::asText)).containsExactly(
            "candidateId",
            "revision",
            "operation",
            "revisionSource",
            "kind",
            "status",
            "closeReason",
            "content",
            "createdSequence",
            "lastEvidenceSequence",
            "aiSemanticRevisionCount",
            "resolvesCandidateId",
            "evidence",
        )
        assertThat(revision.at("/properties/revisionSource/enum").map(JsonNode::asText))
            .containsExactly("LIVE")
        assertThat(revision.at("/properties/operation/description").asText()).isEqualTo(
            "revision을 만든 operation event다. RESOLVE result revision도 CREATE가 아니라 RESOLVE다. " +
                "status와 closeReason을 이 값에서 유도하지 않는다.",
        )
        assertThat(revision.at("/properties/revisionSource/description").asText()).isEqualTo(
            "v1 생산값은 LIVE다. POSTPROCESS는 실제 producer 이슈와 web parser의 선행 수용이 준비된 뒤 " +
                "additive change로 추가한다.",
        )
        assertThat(revision.at("/properties/operation/enum").map(JsonNode::asText)).containsExactly(
            "CREATE",
            "AMEND",
            "CORRECT",
            "RETRACT",
            "RESOLVE",
        ).doesNotContain("REAFFIRM")
        assertThat(revision.at("/properties/kind/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/CandidateKind")
        assertThat(schemas.at("/CandidateKind/enum").map(JsonNode::asText)).containsExactly(
            "AGENDA",
            "DECISION",
            "ACTION_ITEM",
            "ISSUE",
            "QUESTION",
            "STATUS_REPORT",
            "INSIGHT",
        )
        assertThat(revision.path("oneOf")).hasSize(3)
        assertThat(revision.at("/oneOf/0/properties/status/enum").map(JsonNode::asText))
            .containsExactly("OPEN")
        val openCloseReason = revision.at("/oneOf/0/properties/closeReason")
        assertThat(openCloseReason.at("/nullable").asBoolean()).isTrue()
        assertThat(openCloseReason.at("/enum").map { it.isNull }).containsExactly(true)
        assertThat(openCloseReason.has("type")).isFalse()
        assertThat(revision.at("/oneOf/1/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RETRACTED")
        assertThat(revision.at("/oneOf/2/properties/kind/enum").map(JsonNode::asText))
            .containsExactly("QUESTION")
        assertThat(revision.at("/oneOf/2/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RESOLVED")

        val head = schemas.path("CandidateHead")
        assertThat(head.path("oneOf")).hasSize(3)
        assertThat(head.at("/oneOf/0/properties/status/enum").map(JsonNode::asText))
            .containsExactly("OPEN")
        assertThat(head.at("/oneOf/0/properties/closeReason/enum").map { it.isNull })
            .containsExactly(true)
        assertThat(head.at("/oneOf/1/properties/status/enum").map(JsonNode::asText))
            .containsExactly("CLOSED")
        assertThat(head.at("/oneOf/1/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RETRACTED")
        assertThat(head.at("/oneOf/2/properties/kind/enum").map(JsonNode::asText))
            .containsExactly("QUESTION")
        assertThat(head.at("/oneOf/2/properties/status/enum").map(JsonNode::asText))
            .containsExactly("CLOSED")
        assertThat(head.at("/oneOf/2/properties/closeReason/enum").map(JsonNode::asText))
            .containsExactly("RESOLVED")

        val closeReason = revision.at("/properties/closeReason")
        assertThat(closeReason.at("/nullable").asBoolean()).isTrue()
        assertThat(closeReason.at("/enum").map { if (it.isNull) null else it.asText() })
            .containsExactly("RETRACTED", "RESOLVED", null)
        assertThat(revision.at("/properties/resolvesCandidateId/nullable").asBoolean()).isTrue()
        assertThat(revision.at("/properties/resolvesCandidateId/description").asText()).isEqualTo(
            "RESOLVE result면 닫힌 Question candidate ID, 아니면 null",
        )
        assertThat(revision.at("/properties/content/description").asText()).isEqualTo(
            "NFC이며 classifier tiktoken:0.13.0:o200k_base 기준 512 tokens 이하다",
        )

        val evidence = schemas.path("ContextCandidateEvidence")
        assertThat(evidence.path("required").map(JsonNode::asText)).containsExactly(
            "segmentId",
            "sequence",
            "startedAtMs",
            "endedAtMs",
            "text",
            "role",
        )
        assertThat(evidence.at("/properties/role/enum").map(JsonNode::asText)).containsExactly(
            "SUPPORTS",
            "REFUTES",
            "CONDITIONS",
            "RETRACTS",
            "REFERENCES",
        )

        val range = schemas.path("ContextClassificationAppliedRange")
        assertThat(range.path("required").map(JsonNode::asText)).containsExactly(
            "runKey",
            "applyStatus",
            "fromSequence",
            "toSequence",
            "fromStartedAtMs",
            "toEndedAtMs",
            "rawDeltaSaturated",
            "semanticUnitSaturated",
            "appliedAt",
        )
        assertThat(range.at("/properties/applyStatus/enum").map(JsonNode::asText))
            .containsExactly("APPLIED", "PARTIAL_RECORDED")
        assertThat(range.at("/properties/appliedAt/format").asText()).isEqualTo("date-time")
        assertThat(range.at("/properties/rawDeltaSaturated/description").asText()).isEqualTo(
            "raw delta가 상한에 닿아 추가 항목이 있을 수 있다. 추가 항목이 반드시 있다는 뜻은 아니다.",
        )
        assertThat(range.at("/properties/semanticUnitSaturated/description").asText()).isEqualTo(
            "semantic unit 7개 상한 또는 limit drop으로 추가 항목이 있을 수 있다. 추가 항목이 반드시 있다는 뜻은 아니다.",
        )

        val snapshotData = schemas.at("/ContextCandidateSnapshotResponse/properties/data")
        assertThat(snapshotData.path("required").map(JsonNode::asText))
            .containsExactly("candidates", "appliedRanges")
        assertThat(snapshotData.at("/properties/candidates/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/ContextCandidateRevision")
        assertThat(snapshotData.at("/properties/appliedRanges/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/ContextClassificationAppliedRange")
        assertThat(snapshotData.at("/properties/candidates/description").asText()).isEqualTo(
            "(createdSequence, candidateId) 오름차순. OPEN/CLOSED를 모두 포함한다.",
        )
        assertThat(snapshotData.at("/properties/appliedRanges/description").asText()).isEqualTo(
            "(fromSequence, toSequence, runKey) 오름차순. successful run 전체다.",
        )

        val historyData = schemas.at("/ContextCandidateRevisionHistoryResponse/properties/data")
        assertThat(historyData.path("required").map(JsonNode::asText))
            .containsExactly("candidateId", "revisions")
        assertThat(historyData.at("/properties/revisions/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/ContextCandidateRevision")
        assertThat(historyData.at("/properties/revisions/description").asText())
            .isEqualTo("revision 오름차순")
    }

    @Test
    fun `보호 operation의 식별자 보안 공통 401과 오류 예시를 정규화한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("getCurrentUser_UserNotFoundException"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, description: old, version: 0}
            servers: [{url: http://localhost}]
            paths:
              /v1/users/me:
                get:
                  operationId: getCurrentUser_
                  tags: [Users]
                  responses:
                    '200': {description: '200'}
                    '404':
                      description: '404'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/AppErrorResponse'}
                          examples:
                            getCurrentUser_UserNotFoundException:
                              value: '{"success":false,"data":null,"error":{"code":"USER_NOT_FOUND","message":"사용자를 찾을 수 없습니다.","details":null}}'
                    '401':
                      description: '401'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/AppErrorResponse'}
                          examples:
                            getCurrentUser_Unauthorized:
                              value: '{"success":false,"data":null,"error":{"code":"UNAUTHORIZED","message":"인증이 필요합니다.","details":null}}'
            components: {schemas: {}}
            """.trimIndent(),
        )
        writeResource(
            snippets = snippets,
            identifier = "getCurrentUser_UserNotFoundException",
            path = "/v1/users/me",
            method = "GET",
            status = 404,
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val operation = root.at("/paths/~1v1~1users~1me/get")
        assertThat(root.at("/info/title").asText()).isEqualTo("Heymoa API")
        assertThat(root.at("/servers/0/url").asText()).isEqualTo("/")
        assertThat(operation["operationId"].asText()).isEqualTo("getCurrentUser")
        assertThat(operation.at("/security/0/accessCookie").isArray).isTrue()
        assertThat(operation.at("/responses/401/${'$'}ref").asText())
            .isEqualTo("#/components/responses/Unauthorized")
        assertThat(operation.at("/responses/404/description").asText()).isEqualTo("사용자를 찾을 수 없음")
        assertThat(
            operation.at(
                "/responses/404/content/application~1json/examples/USER_NOT_FOUND/value/error/code",
            ).asText(),
        ).isEqualTo("USER_NOT_FOUND")
        assertThat(root.at("/components/securitySchemes/accessCookie/in").asText()).isEqualTo("cookie")
        assertThat(root.at("/components/securitySchemes/accessCookie/name").asText()).isEqualTo("access_token")
        assertThat(root.at("/components/responses/Unauthorized/description").asText()).isEqualTo("인증 필요")
        assertThat(
            root.at(
                "/components/responses/Unauthorized/content/application~1json/examples/UNAUTHORIZED/value/error/code",
            ).asText(),
        ).isEqualTo("UNAUTHORIZED")
        assertThat(root.at("/components/schemas/AppErrorResponse/properties/error/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/AppError")
        assertThat(root.at("/components/schemas/AppError/required").map { it.asText() })
            .contains("code", "message", "details")
        assertThat(root.at("/components/schemas/AppError/properties/details/items/${'$'}ref").asText())
            .isEqualTo("#/components/schemas/AppErrorDetail")
        assertThat(root.at("/components/schemas/AppErrorDetail/required").map { it.asText() })
            .contains("field", "message")
        assertThat(source).doesNotExist()
    }

    @Test
    fun `성공 응답 envelope의 빈 error를 항상 null인 스키마로 좁힌다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("getCurrentUser_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/users/me:
                get:
                  operationId: getCurrentUser_Success
                  responses:
                    '200':
                      description: '200'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/CurrentUserResponse'}
            components:
              schemas:
                CurrentUserResponse:
                  type: object
                  required: [success, data, error]
                  properties:
                    success: {type: boolean}
                    data:
                      type: object
                      required: [userId]
                      properties:
                        userId: {type: string}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("getCurrentUser_Success/resource.json"),
            """
            {
              "operationId":"getCurrentUser_Success",
              "request":{"path":"/v1/users/me","method":"GET","pathParameters":[],"queryParameters":[]},
              "response":{"status":200,"responseFields":[
                {"path":"error","type":"NULL","description":"성공 시 null인 오류 정보","optional":false,"attributes":{"docsNullable":true}},
                {"path":"data.userId","type":"STRING","optional":false,"attributes":{"docsNullable":false,"docsExample":"0HZX2K7M9Q4AC"}}
              ]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val error = root.at("/components/schemas/CurrentUserResponse/properties/error")
        assertThat(error.at("/nullable").asBoolean()).isTrue()
        assertThat(error.at("/description").asText()).isEqualTo("성공 시 null인 오류 정보")
        // enum: [null]이 있어야 null만 통과한다. type을 붙이면 생성기가 가짜 객체 타입을
        // 만들고, allOf로 AppError를 참조하면 실제 `error: null` 응답이 자기 계약을 위반한다.
        assertThat(error.at("/enum").map { it.isNull }).containsExactly(true)
        assertThat(error.has("type")).isFalse()
        assertThat(error.has("allOf")).isFalse()
        // 오류 응답의 data도 항상 null이다.
        val data = root.at("/components/schemas/AppErrorResponse/properties/data")
        assertThat(data.at("/enum").map { it.isNull }).containsExactly(true)
        assertThat(data.has("type")).isFalse()
        assertThat(root.at("/components/schemas/CurrentUserResponse/required").map { it.asText() })
            .contains("error")
    }

    @Test
    fun `정규화한 계약에는 properties 없는 object와 자동 생성 schema 이름이 남지 않는다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("getCurrentUser_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/users/me:
                get:
                  operationId: getCurrentUser_Success
                  responses:
                    '200':
                      description: '200'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/CurrentUserResponse'}
            components:
              schemas:
                CurrentUserResponse:
                  type: object
                  required: [success, data, error]
                  properties:
                    success: {type: boolean}
                    data:
                      type: object
                      required: [userId]
                      properties:
                        userId: {type: string}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("getCurrentUser_Success/resource.json"),
            """
            {
              "operationId":"getCurrentUser_Success",
              "request":{"path":"/v1/users/me","method":"GET","pathParameters":[],"queryParameters":[]},
              "response":{"status":200,"responseFields":[
                {"path":"error","type":"NULL","optional":false,"attributes":{"docsNullable":true}},
                {"path":"data.userId","type":"STRING","optional":false,"attributes":{"docsNullable":false}}
              ]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        assertThat(bareObjectPaths(root, "")).isEmpty()
        assertThat(root.at("/components/schemas").fieldNames().asSequence().toList())
            .allSatisfy { name -> assertThat(name).doesNotMatch(GENERATED_SCHEMA_NAME) }
    }

    /**
     * ★ **지어낸 스키마 이름이 남으면 생성이 멈춘다.**
     *
     * 위 검사는 자기가 만든 fixture만 본다 — 그래서 실제 계약에 해시 둘이
     * (`v1-agent-chats-chatId-messages-…`, `v1-notes-noteId-speakers-label-…`)
     * 남아 있는 동안에도 초록이었다. **판정을 생성기 안으로 옮겨야** 실제 계약을 본다.
     *
     * 이름이 없으면 계약을 읽는 쪽이 그 이름으로 타입을 만들고, 경로가 바뀌면 이름도
     * 같이 바뀐다. 조용히 넘기는 것보다 여기서 멈추는 쪽이 싸다.
     */
    @Test
    fun `지어낸 스키마 이름이 남으면 계약 생성을 멈춘다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/things:
                post:
                  operationId: createThing_Success
                  requestBody:
                    content:
                      application/json:
                        schema: {${'$'}ref: '#/components/schemas/v1-things-553441631'}
                  responses:
                    '200': {description: '200'}
            components:
              schemas:
                v1-things-553441631:
                  type: object
                  properties:
                    name: {type: string}
            """.trimIndent(),
        )

        assertThatThrownBy { OpenApi3Normalizer.normalize(source, snippets, target) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("v1-things-553441631")
            .hasMessageContaining("requestSchema")
    }

    @Test
    fun `resource descriptor 속성으로 nullable optional 예시 enum과 제약을 보정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("getCurrentUser_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/users/me:
                get:
                  operationId: getCurrentUser_Success
                  responses:
                    '200':
                      description: '200'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/CurrentUserResponse'}
            components:
              schemas:
                CurrentUserResponse:
                  type: object
                  required: [success, data, error]
                  properties:
                    success: {type: boolean}
                    data:
                      type: object
                      required: [userId, status]
                      properties:
                        userId: {type: string}
                        status: {type: string}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("getCurrentUser_Success/resource.json"),
            """
            {
              "operationId":"getCurrentUser_Success",
              "request":{"path":"/v1/users/me","method":"GET","pathParameters":[],"queryParameters":[]},
              "response":{"status":200,"responseFields":[
                {"path":"error","type":"NULL","optional":false,"attributes":{"docsNullable":true}},
                {"path":"data.userId","type":"STRING","optional":false,"attributes":{"docsNullable":false,"docsExample":"0HZX2K7M9Q4AC","docsPattern":"^[0-9A-HJKMNP-TV-Z]{13}${'$'}","docsMinLength":13,"docsMaxLength":13}},
                {"path":"data.status","type":"STRING","optional":true,"attributes":{"docsNullable":false,"docsExample":"ACTIVE","docsEnum":["READY","ACTIVE","COMPLETED","INTERRUPTED"]}}
              ]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val schema = root.at("/components/schemas/CurrentUserResponse")
        assertThat(schema.at("/properties/error/nullable").asBoolean()).isTrue()
        assertThat(schema.at("/properties/data/properties/userId/example").asText()).isEqualTo("0HZX2K7M9Q4AC")
        assertThat(schema.at("/properties/data/properties/userId/minLength").asInt()).isEqualTo(13)
        assertThat(schema.at("/properties/data/properties/userId/maxLength").asInt()).isEqualTo(13)
        assertThat(schema.at("/properties/data/properties/userId/pattern").asText())
            .isEqualTo(DocsFixtures.TSID_PATTERN)
        assertThat(schema.at("/properties/data/properties/status/enum").map { it.asText() })
            .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        assertThat(schema.at("/properties/data/required").map { it.asText() }).doesNotContain("status")
    }

    @Test
    fun `request field descriptor 속성으로 요청 schema 계약을 보정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("createWorkspace_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/workspaces:
                post:
                  operationId: createWorkspace_Success
                  requestBody:
                    content:
                      application/json:
                        schema: {${'$'}ref: '#/components/schemas/CreateWorkspaceRequest'}
                        examples:
                          createWorkspace_Success:
                            value: '{"name":"제품 팀","description":"제품을 만드는 팀의 워크스페이스"}'
                  responses:
                    '201': {description: '201'}
            components:
              schemas:
                CreateWorkspaceRequest:
                  type: object
                  required: [name, description, count]
                  properties:
                    name: {type: string}
                    description: {type: string}
                    count: {type: number}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("createWorkspace_Success/resource.json"),
            """
            {
              "operationId":"createWorkspace_Success",
              "request":{
                "path":"/v1/workspaces",
                "method":"POST",
                "pathParameters":[],
                "queryParameters":[],
                "requestFields":[
                  {"path":"name","type":"STRING","description":"워크스페이스 이름","optional":false,"attributes":{"docsNullable":false,"docsExample":"제품 팀","docsMaxLength":100}},
                  {"path":"description","type":"STRING","description":"워크스페이스 설명","optional":true,"attributes":{"docsNullable":true,"docsExample":"제품을 만드는 팀의 워크스페이스","docsMaxLength":1000}},
                  {"path":"count","type":"NUMBER","description":"개수","optional":false,"attributes":{"docsNullable":false,"docsExample":1,"docsFormat":"int32"}}
                ]
              },
              "response":{"status":201,"responseFields":[]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val schema = yamlMapper.readTree(target.toFile()).at("/components/schemas/CreateWorkspaceRequest")
        assertThat(schema.at("/properties/name/example").asText()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
        assertThat(schema.at("/properties/name/description").asText()).isEqualTo("워크스페이스 이름")
        assertThat(schema.at("/properties/name/maxLength").asInt()).isEqualTo(100)
        assertThat(schema.at("/properties/description/nullable").asBoolean()).isTrue()
        assertThat(schema.at("/properties/description/maxLength").asInt()).isEqualTo(1_000)
        assertThat(schema.at("/required").map { it.asText() }).doesNotContain("description")
        assertThat(schema.at("/properties/count/type").asText()).isEqualTo("integer")
        assertThat(schema.at("/properties/count/format").asText()).isEqualTo("int32")
        val requestExample = yamlMapper.readTree(target.toFile()).at(
            "/paths/~1v1~1workspaces/post/requestBody/content/application~1json/examples/createWorkspace_Success/value",
        )
        assertThat(requestExample.isObject).isTrue()
        assertThat(requestExample.path("name").asText()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
    }

    @Test
    fun `internal 경로는 internalToken security와 공통 401을 갖는다`() {
        // 경로 접두사로 판정한다 — 목록으로 관리하면 새 internal 경로의 계약이 필터가 실제로
        // 보호하는 범위와 어긋난다.
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("getInternalNoteContext_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /internal/v1/notes/{noteId}/context:
                get:
                  operationId: getInternalNoteContext_Success
                  responses:
                    '200': {description: '200'}
            components: {schemas: {}}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("getInternalNoteContext_Success/resource.json"),
            """
            {
              "operationId":"getInternalNoteContext_Success",
              "request":{
                "path":"/internal/v1/notes/{noteId}/context",
                "method":"GET",
                "pathParameters":[],
                "queryParameters":[]
              },
              "response":{"status":200,"responseFields":[]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val operation = root.at("/paths/~1internal~1v1~1notes~1{noteId}~1context/get")
        assertThat(operation.at("/security/0/internalToken").isArray).isTrue()
        assertThat(operation.at("/responses/401/${'$'}ref").asText())
            .isEqualTo("#/components/responses/Unauthorized")
        assertThat(root.at("/components/securitySchemes/internalToken/name").asText())
            .isEqualTo("X-Internal-Token")
        assertThat(root.at("/components/securitySchemes/internalToken/in").asText()).isEqualTo("header")
    }

    @Test
    fun `공개 operation이 문서화한 401은 지우지 않는다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/auth/refresh:
                post:
                  operationId: refreshTokens_InvalidRefreshTokenException
                  responses:
                    '200': {description: '200'}
                    '401': {description: '401'}
            components: {schemas: {}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val operation = yamlMapper.readTree(target.toFile()).at("/paths/~1v1~1auth~1refresh/post")
        // 인증이 유스케이스인 경로다. 실패 응답이 계약에서 사라지면 web이 무엇을 받는지 모른다.
        assertThat(operation["responses"].has("401")).isTrue()
        // 공통 Unauthorized ref로 덮이지도 않는다.
        assertThat(operation.at("/responses/401").has("${'$'}ref")).isFalse()
        assertThat(operation["security"]).isEmpty()
    }

    @Test
    fun `공개 operation은 빈 security를 갖고 parameter 계약을 보정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets.resolve("refreshToken_Success"))
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths:
              /v1/auth/refresh:
                post:
                  operationId: refreshToken_Success
                  parameters:
                    - name: status
                      in: query
                      required: false
                      schema: {type: string}
                    - name: Cookie
                      in: header
                      required: false
                      description: 리프레시 토큰 쿠키
                      schema: {type: string}
                  responses:
                    '200': {description: '200'}
            components: {schemas: {}}
            """.trimIndent(),
        )
        Files.writeString(
            snippets.resolve("refreshToken_Success/resource.json"),
            """
            {
              "operationId":"refreshToken_Success",
              "request":{
                "path":"/v1/auth/refresh",
                "method":"POST",
                "pathParameters":[],
                "queryParameters":[
                  {"name":"status","optional":true,"attributes":{"docsNullable":false,"docsExample":"ACTIVE","docsEnum":["READY","ACTIVE","COMPLETED","INTERRUPTED"]}}
                ]
              },
              "response":{"status":200,"responseFields":[]}
            }
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val root = yamlMapper.readTree(target.toFile())
        val operation = root.at("/paths/~1v1~1auth~1refresh/post")
        assertThat(operation["security"].isArray).isTrue()
        assertThat(operation["security"]).isEmpty()
        // 공통 401을 안 붙일 뿐이다. 문서화된 401은 아래 테스트가 지킨다.
        assertThat(operation["responses"].has("401")).isFalse()
        val statusParameter = operation["parameters"].single { it["name"].asText() == "status" }
        assertThat(statusParameter["required"].asBoolean()).isFalse()
        assertThat(statusParameter["example"].asText()).isEqualTo("ACTIVE")
        assertThat(statusParameter.at("/schema/enum").map { it.asText() })
            .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        val refreshTokenCookie = operation["parameters"].single { it["name"].asText() == "refresh_token" }
        assertThat(refreshTokenCookie["in"].asText()).isEqualTo("cookie")
        assertThat(refreshTokenCookie["required"].asBoolean()).isFalse()
        assertThat(refreshTokenCookie["example"].asText()).isEqualTo(DocsFixtures.REFRESH_TOKEN)
        assertThat(operation["parameters"].none { it["name"].asText() == "Cookie" }).isTrue()
    }

    // 계약 전체에서 properties가 없는 `type: object`를 찾는다. 클라이언트 생성기가 이걸
    // `{ [key: string]: unknown }`으로 만들어 타입이 사실상 사라지므로 한 건도 남으면 안 된다.
    private fun bareObjectPaths(node: JsonNode, path: String): List<String> = when {
        node.isObject -> {
            val self = if (
                node.path("type").asText() == "object" &&
                !node.has("properties") &&
                !node.has("additionalProperties") &&
                !node.has("allOf") &&
                !node.has("oneOf")
            ) {
                listOf(path)
            } else {
                emptyList()
            }
            self + node.properties().flatMap { (name, child) -> bareObjectPaths(child, "$path/$name") }
        }

        node.isArray -> node.mapIndexed { index, child -> bareObjectPaths(child, "$path/$index") }.flatten()

        else -> emptyList()
    }

    private fun writeResource(snippets: Path, identifier: String, path: String, method: String, status: Int) {
        Files.writeString(
            snippets.resolve("$identifier/resource.json"),
            """
            {
              "operationId":"$identifier",
              "request":{"path":"$path","method":"$method","pathParameters":[],"queryParameters":[]},
              "response":{"status":$status,"responseFields":[
                {"path":"error.details","type":"VARIES","optional":false,"attributes":{"docsNullable":true}},
                {"path":"error.details[].field","type":"STRING","optional":true,"attributes":{"docsNullable":false,"docsContractRequired":true}},
                {"path":"error.details[].message","type":"STRING","optional":true,"attributes":{"docsNullable":false,"docsContractRequired":true}}
              ]}
            }
            """.trimIndent(),
        )
    }
}

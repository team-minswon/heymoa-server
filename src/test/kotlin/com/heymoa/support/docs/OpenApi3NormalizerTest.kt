package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.dataformat.yaml.YAMLFactory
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
    fun `analysis 후보 원장과 출처 pair를 공유 schema로 고정한다`() {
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
        val ledgerEntry = schemas.path("AnalysisCandidateLedgerEntry")
        assertThat(ledgerEntry.path("required").values().map { it.asString() }).containsExactly(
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
        assertThat(ledgerEntry.at("/oneOf/0/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("OPEN")
        assertThat(ledgerEntry.at("/oneOf/0/properties/closeReason/enum").values().map { it.isNull })
            .containsExactly(true)
        assertThat(ledgerEntry.at("/oneOf/1/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/1/properties/closeReason/enum").values().map(JsonNode::asString))
            .containsExactly("RETRACTED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/kind/enum").values().map(JsonNode::asString))
            .containsExactly("QUESTION")
        assertThat(ledgerEntry.at("/oneOf/2/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/closeReason/enum").values().map(JsonNode::asString))
            .containsExactly("RESOLVED")
        assertThat(ledgerEntry.at("/properties/evidenceLinks").isObject).isTrue()
        assertThat(schemas.at("/AnalysisCandidateEvidenceLink/properties/role/enum").values().map { it.asString() })
            .containsExactly("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES")
        // Jackson 3 의 NullNode.asString() 는 "null" 이 아니라 "" 다. 뜻(= enum 이 null 을 허용한다)을
        // 잃지 않게 노드 종류로 읽는다.
        assertThat(
            ledgerEntry.at("/properties/closeReason/enum").values()
                .map { if (it.isNull) "null" else it.asString() },
        ).containsExactly("RETRACTED", "RESOLVED", "null")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/required").values().map { it.asString() },
        ).doesNotContain("candidateLedger")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/properties/candidateLedger/${'$'}ref").asString(),
        ).isEqualTo("#/components/schemas/AnalysisCandidateLedger")
        assertThat(schemas.at("/AnalysisItem/properties/sourceCandidates/items/${'$'}ref").asString())
            .isEqualTo("#/components/schemas/CandidateRevisionReference")
        assertThat(schemas.at("/CandidateRevisionReference/properties/revision/minimum").asInt()).isEqualTo(1)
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
        assertThat(root.at("/info/title").asString()).isEqualTo("Heymoa API")
        assertThat(root.at("/servers/0/url").asString()).isEqualTo("/")
        assertThat(operation["operationId"].asString()).isEqualTo("getCurrentUser")
        assertThat(operation.at("/security/0/accessCookie").isArray).isTrue()
        assertThat(operation.at("/responses/401/${'$'}ref").asString())
            .isEqualTo("#/components/responses/Unauthorized")
        assertThat(operation.at("/responses/404/description").asString()).isEqualTo("사용자를 찾을 수 없음")
        assertThat(
            operation.at(
                "/responses/404/content/application~1json/examples/USER_NOT_FOUND/value/error/code",
            ).asString(),
        ).isEqualTo("USER_NOT_FOUND")
        assertThat(root.at("/components/securitySchemes/accessCookie/in").asString()).isEqualTo("cookie")
        assertThat(root.at("/components/securitySchemes/accessCookie/name").asString()).isEqualTo("access_token")
        assertThat(root.at("/components/responses/Unauthorized/description").asString()).isEqualTo("인증 필요")
        assertThat(
            root.at(
                "/components/responses/Unauthorized/content/application~1json/examples/UNAUTHORIZED/value/error/code",
            ).asString(),
        ).isEqualTo("UNAUTHORIZED")
        assertThat(root.at("/components/schemas/AppErrorResponse/properties/error/${'$'}ref").asString())
            .isEqualTo("#/components/schemas/AppError")
        assertThat(root.at("/components/schemas/AppError/required").values().map { it.asString() })
            .contains("code", "message", "details")
        assertThat(root.at("/components/schemas/AppError/properties/details/items/${'$'}ref").asString())
            .isEqualTo("#/components/schemas/AppErrorDetail")
        assertThat(root.at("/components/schemas/AppErrorDetail/required").values().map { it.asString() })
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
        assertThat(error.at("/description").asString()).isEqualTo("성공 시 null인 오류 정보")
        // enum: [null]이 있어야 null만 통과한다. type을 붙이면 생성기가 가짜 객체 타입을
        // 만들고, allOf로 AppError를 참조하면 실제 `error: null` 응답이 자기 계약을 위반한다.
        assertThat(error.at("/enum").values().map { it.isNull }).containsExactly(true)
        assertThat(error.has("type")).isFalse()
        assertThat(error.has("allOf")).isFalse()
        // 오류 응답의 data도 항상 null이다.
        val data = root.at("/components/schemas/AppErrorResponse/properties/data")
        assertThat(data.at("/enum").values().map { it.isNull }).containsExactly(true)
        assertThat(data.has("type")).isFalse()
        assertThat(root.at("/components/schemas/CurrentUserResponse/required").values().map { it.asString() })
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
        assertThat(root.at("/components/schemas").propertyNames().asSequence().toList())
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
    // 이름만 참조하고 스키마를 안 심으면 계약 파일은 멀쩡해 보인다. 깨지는 곳은 읽는 쪽이고,
    // `pnpm orval`이 INVALID_REFERENCE로 멈추며 생성 클라이언트가 통째로 사라진다.
    @Test
    fun `정의 없는 스키마를 참조하면 계약 생성을 멈춘다`() {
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
                get:
                  operationId: getThing_Success
                  responses:
                    '200':
                      description: '200'
                      content:
                        application/json:
                          schema: {${'$'}ref: '#/components/schemas/ThingResponse'}
            components:
              schemas:
                ThingResponse:
                  type: object
                  properties:
                    digest: {${'$'}ref: '#/components/schemas/NeverDefined'}
            """.trimIndent(),
        )

        assertThatThrownBy { OpenApi3Normalizer.normalize(source, snippets, target) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("NeverDefined")
    }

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
        assertThat(schema.at("/properties/data/properties/userId/example").asString()).isEqualTo("0HZX2K7M9Q4AC")
        assertThat(schema.at("/properties/data/properties/userId/minLength").asInt()).isEqualTo(13)
        assertThat(schema.at("/properties/data/properties/userId/maxLength").asInt()).isEqualTo(13)
        assertThat(schema.at("/properties/data/properties/userId/pattern").asString())
            .isEqualTo(DocsFixtures.TSID_PATTERN)
        assertThat(schema.at("/properties/data/properties/status/enum").values().map { it.asString() })
            .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        assertThat(schema.at("/properties/data/required").values().map { it.asString() }).doesNotContain("status")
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
        assertThat(schema.at("/properties/name/example").asString()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
        assertThat(schema.at("/properties/name/description").asString()).isEqualTo("워크스페이스 이름")
        assertThat(schema.at("/properties/name/maxLength").asInt()).isEqualTo(100)
        assertThat(schema.at("/properties/description/nullable").asBoolean()).isTrue()
        assertThat(schema.at("/properties/description/maxLength").asInt()).isEqualTo(1_000)
        assertThat(schema.at("/required").values().map { it.asString() }).doesNotContain("description")
        assertThat(schema.at("/properties/count/type").asString()).isEqualTo("integer")
        assertThat(schema.at("/properties/count/format").asString()).isEqualTo("int32")
        val requestExample = yamlMapper.readTree(target.toFile()).at(
            "/paths/~1v1~1workspaces/post/requestBody/content/application~1json/examples/createWorkspace_Success/value",
        )
        assertThat(requestExample.isObject).isTrue()
        assertThat(requestExample.path("name").asString()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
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
        assertThat(operation.at("/responses/401/${'$'}ref").asString())
            .isEqualTo("#/components/responses/Unauthorized")
        assertThat(root.at("/components/securitySchemes/internalToken/name").asString())
            .isEqualTo("X-Internal-Token")
        assertThat(root.at("/components/securitySchemes/internalToken/in").asString()).isEqualTo("header")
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
        val statusParameter = operation["parameters"].single { it["name"].asString() == "status" }
        assertThat(statusParameter["required"].asBoolean()).isFalse()
        assertThat(statusParameter["example"].asString()).isEqualTo("ACTIVE")
        assertThat(statusParameter.at("/schema/enum").values().map { it.asString() })
            .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        val refreshTokenCookie = operation["parameters"].single { it["name"].asString() == "refresh_token" }
        assertThat(refreshTokenCookie["in"].asString()).isEqualTo("cookie")
        assertThat(refreshTokenCookie["required"].asBoolean()).isFalse()
        assertThat(refreshTokenCookie["example"].asString()).isEqualTo(DocsFixtures.REFRESH_TOKEN)
        assertThat(operation["parameters"].none { it["name"].asString() == "Cookie" }).isTrue()
    }

    // 계약 전체에서 properties가 없는 `type: object`를 찾는다. 클라이언트 생성기가 이걸
    // `{ [key: string]: unknown }`으로 만들어 타입이 사실상 사라지므로 한 건도 남으면 안 된다.
    private fun bareObjectPaths(node: JsonNode, path: String): List<String> = when {
        node.isObject -> {
            val self = if (
                node.path("type").asString() == "object" &&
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

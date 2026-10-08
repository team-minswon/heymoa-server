package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerOperationSecurityTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `세션 탐침은 GET만 공개 계약이며 다른 메서드는 보호 계약입니다`() {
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
              /v1/auth/session:
                get:
                  operationId: getAuthSession_Success
                  responses:
                    '200': {description: '200'}
                post:
                  operationId: protectedSession_Success
                  responses:
                    '200': {description: '200'}
            components: {schemas: {}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val path = openApiYamlMapper.readTree(target.toFile()).at("/paths/~1v1~1auth~1session")
        assertThat(path.at("/get/security")).isEmpty()
        assertThat(path.at("/get/responses").has("401")).isFalse()
        assertThat(path.at("/post/security/0/accessCookie").isArray).isTrue()
        assertThat(path.at("/post/responses").has("401")).isTrue()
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

        val root = openApiYamlMapper.readTree(target.toFile())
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

        val root = openApiYamlMapper.readTree(target.toFile())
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

        val operation = openApiYamlMapper.readTree(target.toFile()).at("/paths/~1v1~1auth~1refresh/post")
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

        val root = openApiYamlMapper.readTree(target.toFile())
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

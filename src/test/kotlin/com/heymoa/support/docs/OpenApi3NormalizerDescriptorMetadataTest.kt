package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerDescriptorMetadataTest {
    @TempDir
    lateinit var tempDir: Path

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

        val root = openApiYamlMapper.readTree(target.toFile())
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

        val schema = openApiYamlMapper.readTree(target.toFile()).at("/components/schemas/CreateWorkspaceRequest")
        assertThat(schema.at("/properties/name/example").asString()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
        assertThat(schema.at("/properties/name/description").asString()).isEqualTo("워크스페이스 이름")
        assertThat(schema.at("/properties/name/maxLength").asInt()).isEqualTo(100)
        assertThat(schema.at("/properties/description/nullable").asBoolean()).isTrue()
        assertThat(schema.at("/properties/description/maxLength").asInt()).isEqualTo(1_000)
        assertThat(schema.at("/required").values().map { it.asString() }).doesNotContain("description")
        assertThat(schema.at("/properties/count/type").asString()).isEqualTo("integer")
        assertThat(schema.at("/properties/count/format").asString()).isEqualTo("int32")
        val requestExample = openApiYamlMapper.readTree(target.toFile()).at(
            "/paths/~1v1~1workspaces/post/requestBody/content/application~1json/examples/createWorkspace_Success/value",
        )
        assertThat(requestExample.isObject).isTrue()
        assertThat(requestExample.path("name").asString()).isEqualTo(DocsFixtures.WORKSPACE_NAME)
    }
}

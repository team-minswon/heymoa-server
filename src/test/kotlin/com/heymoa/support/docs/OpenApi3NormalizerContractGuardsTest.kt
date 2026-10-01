package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerContractGuardsTest {
    @TempDir
    lateinit var tempDir: Path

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

        val root = openApiYamlMapper.readTree(target.toFile())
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
}

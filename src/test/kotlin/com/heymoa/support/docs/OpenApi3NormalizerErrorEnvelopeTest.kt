package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerErrorEnvelopeTest {
    @TempDir
    lateinit var tempDir: Path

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

        val root = openApiYamlMapper.readTree(target.toFile())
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
}

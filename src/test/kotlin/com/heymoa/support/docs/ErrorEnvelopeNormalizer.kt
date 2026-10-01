package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.REF
import com.heymoa.support.docs.OpenApiSchemaBuilders.httpMethods
import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import com.heymoa.support.docs.OpenApiSchemaBuilders.refSchema
import com.heymoa.support.docs.OpenApiSchemaBuilders.referencedSchemaNames
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

internal object ErrorEnvelopeNormalizer {
    private const val EVENT_STREAM_MEDIA_TYPE = "text/event-stream"

    /**
     * SSE 응답 본문은 문자열 스트림이지 객체가 아니다. restdocs-api-spec은 응답 필드가 없는
     * `text/event-stream`을 `type: object`(빈 스키마)로 떨어뜨리는데, 그러면 클라이언트 생성기가
     * `{ [key: string]: unknown }` 타입을 만들고 거기에 SSE 텍스트 example을 대입해 컴파일이 깨진다.
     * 이벤트별 payload 계약은 AsyncAPI(contracts/asyncapi-web-server.yml)가 갖고 있으므로
     * 여기서는 본문이 문자열이라는 사실만 정확히 표현한다.
     */
    fun normalizeEventStreamSchemas(root: ObjectNode) {
        val paths = root.path("paths") as? ObjectNode ?: return
        val replaced = mutableSetOf<String>()

        paths.properties().forEach { (_, pathItem) ->
            httpMethods.forEach { method ->
                val responses = pathItem.path(method).path("responses") as? ObjectNode ?: return@forEach
                responses.properties().forEach { (_, response) ->
                    val schema = response.path("content")
                        .path(EVENT_STREAM_MEDIA_TYPE)
                        .path("schema") as? ObjectNode ?: return@forEach
                    (schema.path("${'$'}ref").takeIf { it.isString }?.asString())
                        ?.substringAfterLast('/')
                        ?.let(replaced::add)
                    schema.removeAll()
                    schema.put("type", "string")
                    schema.put("description", "SSE 이벤트 스트림. 이벤트별 payload는 AsyncAPI 계약을 따른다.")
                }
            }
        }

        // 더 이상 참조되지 않는 placeholder 스키마를 지운다 — 남기면 생성기가 죽은 모델을 만든다.
        //
        // **다른 자리가 아직 그 이름을 가리키면 안 지운다.** 지우는 순간 그쪽이 깨진 참조가 되고
        // 계약 파일은 멀쩡해 보인다. 자동 생성 이름이라 남겨 두면 [requireNamedSchemas] 가 크게
        // 잡아 준다 — 실제로 회의 분석 callback 의 409 가 SSE 와 같은 이름을 공유해 그렇게 샜다.
        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        val referenced = referencedSchemaNames(root)
        replaced.filterNot(referenced::contains).forEach(schemas::remove)
    }

    /**
     * `AppErrorResponse` 안에 인라인으로 있던 오류 객체를 `AppError`/`AppErrorDetail` 컴포넌트로 들어올린다.
     * descriptor metadata 적용이 끝난 뒤에 실행해야 한다 — descriptor는 `error.details[].field`처럼
     * 인라인 경로를 따라 걷기 때문에, 먼저 `$ref`로 바꿔두면 `$ref` 옆에 properties가 다시 생겨 깨진다.
     */
    fun extractAppErrorSchema(root: ObjectNode) {
        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        val appErrorResponse = schemas.path("AppErrorResponse") as? ObjectNode ?: return
        val properties = appErrorResponse.path("properties") as? ObjectNode ?: return
        val error = properties.path("error") as? ObjectNode ?: return
        if (error.has(REF)) return

        (error.path("properties").path("details") as? ObjectNode)?.let { details ->
            val items = details.path("items") as? ObjectNode ?: return@let
            schemas.set("AppErrorDetail", items.deepCopy().put("title", "AppErrorDetail"))
            details.set("items", refSchema("AppErrorDetail"))
        }
        // nullable은 쓰는 쪽 계약이다. 컴포넌트 자체에 남기면 성공 응답의 nullable과 충돌해 보인다.
        val appError = error.deepCopy().apply {
            put("title", "AppError")
            remove("nullable")
        }
        schemas.set("AppError", appError)
        properties.set("error", refSchema("AppError"))

        // 오류 응답의 data는 항상 null이다.
        (properties.path("data") as? ObjectNode)?.let(::narrowToAlwaysNull)
    }

    /**
     * 성공 응답 envelope의 `error`는 런타임에 **항상 null**이다. 그런데 descriptor의
     * `JsonFieldType.NULL`이 properties 없는 `type: object`로 떨어져 생성기가
     * `{ [key: string]: unknown } | null`이라는 가짜 객체 타입을 만든다.
     */
    fun normalizeEnvelopeErrorSchemas(root: ObjectNode) {
        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        schemas.properties().forEach { (name, schema) ->
            if (name == "AppErrorResponse") return@forEach
            replaceBareErrorProperty(schema)
        }
    }

    private fun replaceBareErrorProperty(node: JsonNode) {
        if (node !is ObjectNode) return
        val properties = node.path("properties") as? ObjectNode
        val error = properties?.path("error") as? ObjectNode
        if (error != null && error.isBareObject()) narrowToAlwaysNull(error)
        node.properties().forEach { (_, child) -> replaceBareErrorProperty(child) }
    }

    /**
     * "항상 null"을 OpenAPI 3.0으로 적는다. 표기별로 실제 도구의 동작을 측정해서 고른 결과다
     * (`@openapi-contrib/openapi-schema-to-json-schema` + ajv 검증, orval 8.16 타입 생성).
     *
     * | 표기 | 검증 | 생성 타입 |
     * |---|---|---|
     * | `type: object` + `nullable` | 임의 객체도 통과 | `{ [key: string]: unknown } \| null` |
     * | `nullable`만 | **아무 값이나 통과** (빈 스키마) | `unknown \| null` |
     * | `allOf: [$ref AppError]` + `nullable` | **null이 거부됨** — 자기 응답을 위반 | `AppError \| null` |
     * | `nullable` + `enum: [null]` | **null만 통과** | `null` |
     *
     * 마지막이 두 축 모두에서 유일하게 정확하다. 생성기가 값 없는 const를 하나 만들지만
     * 그 타입은 `never | null`, 즉 `null`로 정확히 접힌다.
     */
    private fun narrowToAlwaysNull(schema: ObjectNode) {
        val description = schema.path("description").asString()
        schema.removeAll()
        schema.put("nullable", true)
        schema.putArray("enum").addNull()
        if (description.isNotBlank()) schema.put("description", description)
    }

    private fun ObjectNode.isBareObject(): Boolean = path("type").asString() == "object" &&
        !has("properties") &&
        !has("additionalProperties") &&
        !has("allOf")

    fun appErrorResponseSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AppErrorResponse")
        put("type", "object")
        putArray("required").add("success").add("data").add("error")
        putObject("properties").apply {
            putObject("success").put("type", "boolean")
            putObject("data").apply {
                put("type", "object")
                put("nullable", true)
            }
            putObject("error").apply {
                put("type", "object")
                putArray("required").add("code").add("message").add("details")
                putObject("properties").apply {
                    putObject("code").put("type", "string").put("example", "WORKSPACE_NOT_FOUND")
                    putObject("message").put("type", "string").put("example", "워크스페이스를 찾을 수 없습니다.")
                    putObject("details").apply {
                        put("type", "array")
                        put("nullable", true)
                        putObject("items").apply {
                            put("type", "object")
                            putArray("required").add("field").add("message")
                            putObject("properties").apply {
                                putObject("field").put("type", "string").put("example", "name")
                                putObject("message").put("type", "string").put("example", "이름은 필수입니다.")
                            }
                        }
                    }
                }
            }
        }
    }
}

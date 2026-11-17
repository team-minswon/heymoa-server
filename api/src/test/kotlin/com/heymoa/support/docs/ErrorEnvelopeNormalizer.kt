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

    /** restdocs-api-spec 은 `text/event-stream` 을 빈 `type: object` 로 떨어뜨려 생성 타입에 SSE 텍스트 예시가 안 맞습니다. 본문을 문자열로 적습니다. */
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

        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        val referenced = referencedSchemaNames(root)
        replaced.filterNot(referenced::contains).forEach(schemas::remove)
    }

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
        val appError = error.deepCopy().apply {
            put("title", "AppError")
            remove("nullable")
        }
        schemas.set("AppError", appError)
        properties.set("error", refSchema("AppError"))

        (properties.path("data") as? ObjectNode)?.let(::narrowToAlwaysNull)
    }

    /** descriptor 의 `JsonFieldType.NULL` 은 properties 없는 `type: object` 가 되어 생성기가 가짜 객체 타입을 만듭니다. */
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
     * 항상 null 을 OpenAPI 3.0 으로 적습니다. ajv 검증과 orval 타입 생성에서 null 만 통과시키고 `null` 타입이 되는 것은
     * `nullable` + `enum: [null]` 뿐입니다. `nullable` 만 쓰면 아무 값이나 통과하고, `$ref` 를 `allOf` 로 감싸면 null 을 거부합니다.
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

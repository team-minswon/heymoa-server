package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

object OpenApi3Normalizer {
    private val yamlMapper = ObjectMapper(YAMLFactory())
    private val jsonMapper = ObjectMapper()
    private val httpMethods = setOf("get", "post", "put", "patch", "delete")
    private val analysisCallbackKey = OperationKey("/internal/v1/callbacks/analyses/{analysisId}", "post")
    private val publicOperations = setOf(
        OperationKey("/v1/auth/refresh", "post"),
        OperationKey("/v1/auth/logout", "post"),
        OperationKey("/v1/integrations/{provider}/callback", "get"),
    )

    private val refreshTokenCookieOperations = setOf(
        OperationKey("/v1/auth/refresh", "post"),
        OperationKey("/v1/auth/logout", "post"),
    )
    private const val INTERNAL_PATH_PREFIX = "/internal/"
    private const val EVENT_STREAM_MEDIA_TYPE = "text/event-stream"
    private const val REF = "${'$'}ref"
    private val documentSuffix = Regex("_(Success|Unauthorized|Forbidden|BadRequest|[A-Z][A-Za-z0-9]*Exception)$")

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "source, snippets, target 경로가 필요합니다." }
        normalize(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]))
    }

    fun normalize(source: Path, snippets: Path, target: Path) {
        val root = yamlMapper.readTree(source.toFile()) as ObjectNode
        val resources = readResources(snippets)

        normalizeInfo(root)
        addCommonComponents(root)
        normalizeOperations(root, resources)
        normalizeAnalysisCallbackSchema(root)
        normalizeEventStreamSchemas(root)
        extractAppErrorSchema(root)
        normalizeEnvelopeErrorSchemas(root)

        Files.createDirectories(target.parent)
        yamlMapper.writeValue(target.toFile(), root)
        if (source != target) source.deleteIfExists()
    }

    private fun readResources(snippets: Path): List<ResourceMetadata> {
        if (!Files.exists(snippets)) return emptyList()

        return Files.walk(snippets).use { paths ->
            paths
                .filter { it.isRegularFile() && it.name == "resource.json" }
                .map { jsonMapper.readTree(it.toFile()) }
                .map { resource ->
                    val request = resource.path("request")
                    val response = resource.path("response")
                    ResourceMetadata(
                        operationId = resource.path("operationId").asText(),
                        key = OperationKey(
                            path = request.path("path").asText(),
                            method = request.path("method").asText().lowercase(),
                        ),
                        status = response.path("status").asText(),
                        requestFields = readDescriptors(request.path("requestFields")),
                        responseFields = readDescriptors(response.path("responseFields")),
                        pathParameters = readDescriptors(request.path("pathParameters")),
                        queryParameters = readDescriptors(request.path("queryParameters")),
                    )
                }
                .toList()
        }
    }

    private fun readDescriptors(node: JsonNode): List<DescriptorMetadata> = node.map { descriptor ->
        DescriptorMetadata(
            path = descriptor.path("path").asText(descriptor.path("name").asText()),
            description = descriptor.path("description").asText(),
            optional = descriptor.path("optional").asBoolean(false),
            type = descriptor.path("type").asText(),
            attributes = descriptor.path("attributes"),
        )
    }

    private fun normalizeInfo(root: ObjectNode) {
        root.objectNode("info").apply {
            put("title", "Heymoa API")
            put("description", "Heymoa 서버 REST API")
            put("version", "1.0.0")
        }
        root.putArray("servers").addObject().put("url", "/")
    }

    private fun addCommonComponents(root: ObjectNode) {
        val components = root.objectNode("components")
        val schemas = components.objectNode("schemas")
        schemas.set<ObjectNode>("AppErrorResponse", appErrorResponseSchema())

        val securitySchemes = components.objectNode("securitySchemes")
        securitySchemes
            .putObject("accessCookie")
            .apply {
                put("type", "apiKey")
                put("in", "cookie")
                put("name", "access_token")
                put("description", "로그인 후 발급되는 HttpOnly access token 쿠키")
            }
        securitySchemes
            .putObject("internalToken")
            .apply {
                put("type", "apiKey")
                put("in", "header")
                put("name", "X-Internal-Token")
                put("description", "heymoa-ai와 공유하는 내부 시크릿. /internal 하위 전 경로에 필요하다")
            }

        val unauthorizedExample = jsonMapper.createObjectNode().apply {
            put("success", false)
            putNull("data")
            putObject("error").apply {
                put("code", "UNAUTHORIZED")
                put("message", "인증이 필요합니다.")
                putNull("details")
            }
        }
        components.objectNode("responses")
            .putObject("Unauthorized")
            .apply {
                put("description", "인증 필요")
                putObject("content")
                    .putObject("application/json")
                    .apply {
                        putObject("schema").put("${'$'}ref", "#/components/schemas/AppErrorResponse")
                        putObject("examples")
                            .putObject("UNAUTHORIZED")
                            .set<JsonNode>("value", unauthorizedExample)
                    }
            }
    }

    /**
     * SSE 응답 본문은 문자열 스트림이지 객체가 아니다. restdocs-api-spec은 응답 필드가 없는
     * `text/event-stream`을 `type: object`(빈 스키마)로 떨어뜨리는데, 그러면 클라이언트 생성기가
     * `{ [key: string]: unknown }` 타입을 만들고 거기에 SSE 텍스트 example을 대입해 컴파일이 깨진다.
     * 이벤트별 payload 계약은 AsyncAPI(contracts/asyncapi-web-server.yml)가 갖고 있으므로
     * 여기서는 본문이 문자열이라는 사실만 정확히 표현한다.
     */
    private fun normalizeEventStreamSchemas(root: ObjectNode) {
        val paths = root.path("paths") as? ObjectNode ?: return
        val replaced = mutableSetOf<String>()

        paths.fields().forEach { (_, pathItem) ->
            httpMethods.forEach { method ->
                val responses = pathItem.path(method).path("responses") as? ObjectNode ?: return@forEach
                responses.fields().forEach { (_, response) ->
                    val schema = response.path("content")
                        .path(EVENT_STREAM_MEDIA_TYPE)
                        .path("schema") as? ObjectNode ?: return@forEach
                    (schema.path("${'$'}ref").takeIf { it.isTextual }?.asText())
                        ?.substringAfterLast('/')
                        ?.let(replaced::add)
                    schema.removeAll()
                    schema.put("type", "string")
                    schema.put("description", "SSE 이벤트 스트림. 이벤트별 payload는 AsyncAPI 계약을 따른다.")
                }
            }
        }

        // 더 이상 참조되지 않는 placeholder 스키마를 지운다 — 남기면 생성기가 죽은 모델을 만든다.
        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        replaced.forEach(schemas::remove)
    }

    /**
     * `AppErrorResponse` 안에 인라인으로 있던 오류 객체를 `AppError`/`AppErrorDetail` 컴포넌트로 들어올린다.
     * descriptor metadata 적용이 끝난 뒤에 실행해야 한다 — descriptor는 `error.details[].field`처럼
     * 인라인 경로를 따라 걷기 때문에, 먼저 `$ref`로 바꿔두면 `$ref` 옆에 properties가 다시 생겨 깨진다.
     */
    private fun extractAppErrorSchema(root: ObjectNode) {
        val schemas = (root.path("components") as? ObjectNode)?.path("schemas") as? ObjectNode ?: return
        val appErrorResponse = schemas.path("AppErrorResponse") as? ObjectNode ?: return
        val properties = appErrorResponse.path("properties") as? ObjectNode ?: return
        val error = properties.path("error") as? ObjectNode ?: return
        if (error.has(REF)) return

        (error.path("properties").path("details") as? ObjectNode)?.let { details ->
            val items = details.path("items") as? ObjectNode ?: return@let
            schemas.set<ObjectNode>("AppErrorDetail", items.deepCopy().put("title", "AppErrorDetail"))
            details.set<ObjectNode>("items", schemaRef("AppErrorDetail"))
        }
        // nullable은 쓰는 쪽 계약이다. 컴포넌트 자체에 남기면 성공 응답의 nullable과 충돌해 보인다.
        val appError = error.deepCopy().apply {
            put("title", "AppError")
            remove("nullable")
        }
        schemas.set<ObjectNode>("AppError", appError)
        properties.set<ObjectNode>("error", schemaRef("AppError"))

        // 오류 응답의 data는 항상 null이고 공유할 타입이 없다. OpenAPI 3.0에는 "항상 null" 타입이 없어
        // 어떻게 써도 정확하지 않은데, orval 실측 결과 `type`을 아예 빼는 쪽이 가장 낫다.
        // `type: object`는 (properties를 비우고 additionalProperties를 false로 닫아도)
        // `{ [key: string]: unknown } | null`이라는 가짜 객체 타입과 전용 모델 파일을 만들고,
        // `enum: [null]`은 값이 없는 const를 만든다. type을 빼면 `unknown | null`로 인라인된다.
        (properties.path("data") as? ObjectNode)?.apply {
            val description = path("description").asText()
            removeAll()
            put("nullable", true)
            if (description.isNotBlank()) put("description", description)
        }
    }

    /**
     * 성공 응답 envelope의 `error`는 런타임에 항상 null이지만, descriptor의 `JsonFieldType.NULL`이
     * properties 없는 `type: object`로 떨어져 생성기가 `{ [key: string]: unknown } | null`을 만든다.
     * 오류 응답과 같은 `AppError`를 가리키게 해서 클라이언트가 한 타입으로 다루도록 한다.
     * OpenAPI 3.0은 `$ref` 옆에 `nullable`을 두지 못하므로 `allOf` 한 겹이 필요하다.
     */
    private fun normalizeEnvelopeErrorSchemas(root: ObjectNode) {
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
        if (error != null && error.isBareObject()) {
            val description = error.path("description").asText()
            error.removeAll()
            // `type: object`를 남긴다. OpenAPI 3.0의 nullable은 "type이 지정한 허용 타입에 null을
            // 더한다"고 정의돼 있어, type이 없으면 엄격한 validator가 nullable을 무시하고 실제
            // `error: null` 응답을 계약 위반으로 본다. type을 붙여도 생성기 출력은 `AppError | null`로 같다.
            error.put("type", "object")
            error.putArray("allOf").add(schemaRef("AppError"))
            error.put("nullable", true)
            if (description.isNotBlank()) error.put("description", description)
        }
        node.properties().forEach { (_, child) -> replaceBareErrorProperty(child) }
    }

    private fun ObjectNode.isBareObject(): Boolean = path("type").asText() == "object" &&
        !has("properties") &&
        !has("additionalProperties") &&
        !has("allOf")

    private fun schemaRef(name: String): ObjectNode =
        jsonMapper.createObjectNode().put(REF, "#/components/schemas/$name")

    // 콜백 요청은 status로 구분되는 SUCCEEDED|FAILED 두 payload다. restdocs-api-spec은 한 operation의
    // 여러 문서 리소스를 하나의 request schema로 병합하므로, 계약이 실제 oneOf를 표현하도록 여기서 후처리한다.
    private fun normalizeAnalysisCallbackSchema(root: ObjectNode) {
        val schemas = (root.path("components") as? ObjectNode)?.objectNode("schemas") ?: return
        if (!schemas.has("AnalysisResultCallback")) return

        schemas.set<ObjectNode>("AnalysisSucceededCallback", analysisSucceededCallbackSchema())
        schemas.set<ObjectNode>("AnalysisFailedCallback", analysisFailedCallbackSchema())
        schemas.set<ObjectNode>("AnalysisResultCallback", analysisResultCallbackSchema())

        val schemaNode = root.path("paths")
            .path(analysisCallbackKey.path)
            .path(analysisCallbackKey.method)
            .path("requestBody")
            .path("content")
            .path("application/json")
            .path("schema") as? ObjectNode ?: return
        schemaNode.removeAll()
        schemaNode.put("${'$'}ref", "#/components/schemas/AnalysisResultCallback")
    }

    private fun analysisResultCallbackSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisResultCallback")
        putArray("oneOf").apply {
            addObject().put("${'$'}ref", "#/components/schemas/AnalysisSucceededCallback")
            addObject().put("${'$'}ref", "#/components/schemas/AnalysisFailedCallback")
        }
        putObject("discriminator").apply {
            put("propertyName", "status")
            putObject("mapping").apply {
                put("SUCCEEDED", "#/components/schemas/AnalysisSucceededCallback")
                put("FAILED", "#/components/schemas/AnalysisFailedCallback")
            }
        }
    }

    private fun analysisSucceededCallbackSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisSucceededCallback")
        put("type", "object")
        putArray("required").add("status").add("overview").add("actionItems").add("insights")
        putObject("properties").apply {
            putObject("status").apply {
                put("type", "string")
                put("description", "SUCCEEDED 고정")
                putArray("enum").add("SUCCEEDED")
                put("example", "SUCCEEDED")
            }
            putObject("overview")
                .put("type", "string")
                .put("description", "회의 개요 (markdown)")
                .put("example", "## 개요\n주간 회의에서 다음 스프린트 범위를 정했다.")
            putObject("actionItems")
                .put("type", "string")
                .put("description", "action item 목록 (markdown)")
                .put("example", "- [ ] 김민수: 계약 문서 갱신")
            putObject("insights")
                .put("type", "string")
                .put("description", "insight 목록 (markdown)")
                .put("example", "- 배포 주기가 병목이다.")
        }
    }

    private fun analysisFailedCallbackSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisFailedCallback")
        put("type", "object")
        putArray("required").add("status").add("error")
        putObject("properties").apply {
            putObject("status").apply {
                put("type", "string")
                put("description", "FAILED 고정")
                putArray("enum").add("FAILED")
                put("example", "FAILED")
            }
            putObject("error").apply {
                put("type", "object")
                putArray("required").add("code").add("message")
                putObject("properties").apply {
                    putObject("code")
                        .put("type", "string")
                        .put("description", "기계 판독용 에러 코드")
                        .put("example", "ANALYSIS_TIMEOUT")
                    putObject("message")
                        .put("type", "string")
                        .put("description", "에러 메시지")
                        .put("example", "분석이 제한 시간을 초과했습니다.")
                }
            }
        }
    }

    private fun appErrorResponseSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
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

    private fun normalizeOperations(root: ObjectNode, resources: List<ResourceMetadata>) {
        val paths = root.path("paths") as? ObjectNode ?: return
        paths.properties().forEach { (path, pathNode) ->
            val pathObject = pathNode as? ObjectNode ?: return@forEach
            pathObject.properties().forEach methodLoop@{ (method, operationNode) ->
                if (method !in httpMethods) return@methodLoop
                val operation = operationNode as? ObjectNode ?: return@methodLoop
                val key = OperationKey(path, method)
                normalizeOperation(root, operation, key, resources.filter { it.key == key })
            }
        }
    }

    private fun normalizeOperation(
        root: ObjectNode,
        operation: ObjectNode,
        key: OperationKey,
        resources: List<ResourceMetadata>,
    ) {
        val currentId = operation.path("operationId").asText()
        val normalizedId = currentId.removeSuffix("_").replace(documentSuffix, "")
        operation.put("operationId", normalizedId)

        // heymoa-ai 전용 내부 경로는 쿠키가 아니라 X-Internal-Token으로 인증한다. 경로 접두사로
        // 판정하고 publicOperations보다 **먼저** 보는 이유: InternalTokenAuthenticationFilter도
        // 접두사로 걸리므로, 목록에 넣고 빼는 것으로 계약이 실제 인증과 어긋나면 안 된다.
        val internal = key.path.startsWith(INTERNAL_PATH_PREFIX)
        when {
            internal -> operation.putArray("security").addObject().putArray("internalToken")
            key in publicOperations -> operation.putArray("security")
            else -> operation.putArray("security").addObject().putArray("accessCookie")
        }

        resources.forEach { resource ->
            applyRequestFieldMetadata(root, operation, resource)
            applyFieldMetadata(root, operation, resource)
            applyParameterMetadata(operation, resource)
        }
        normalizeRequestExamples(operation)
        normalizeRefreshTokenCookie(operation, key)
        normalizeResponses(operation, key, internal || key !in publicOperations)
    }

    private fun normalizeRefreshTokenCookie(operation: ObjectNode, key: OperationKey) {
        if (key !in refreshTokenCookieOperations) return
        val parameters = operation.path("parameters") as? ArrayNode ?: return
        val cookieHeader = parameters
            .filterIsInstance<ObjectNode>()
            .firstOrNull { it.path("name").asText().equals("Cookie", ignoreCase = true) }
            ?: return

        cookieHeader.put("name", "refresh_token")
        cookieHeader.put("in", "cookie")
        val rawExample = cookieHeader.path("example").asText()
        val example = rawExample
            .substringAfter("refresh_token=", rawExample)
            .ifBlank { DocsFixtures.REFRESH_TOKEN }
        cookieHeader.put("example", example)
    }

    private fun normalizeRequestExamples(operation: ObjectNode) {
        val examples = operation.path("requestBody")
            .path("content")
            .path("application/json")
            .path("examples") as? ObjectNode ?: return

        examples.properties().forEach { (_, exampleNode) ->
            val example = exampleNode as? ObjectNode ?: return@forEach
            val value = example.path("value")
            if (value.isTextual) {
                runCatching { jsonMapper.readTree(value.asText()) }
                    .getOrNull()
                    ?.let { example.set<JsonNode>("value", it) }
            }
        }
    }

    private fun applyRequestFieldMetadata(root: ObjectNode, operation: ObjectNode, resource: ResourceMetadata) {
        val schemaNode = operation.path("requestBody")
            .path("content")
            .path("application/json")
            .path("schema") as? ObjectNode ?: return
        val schema = resolveSchema(root, schemaNode) ?: return

        resource.requestFields.forEach { descriptor ->
            val fieldSchema = schemaAtPath(schema, descriptor.path, descriptor.type) ?: return@forEach
            applyAttributes(fieldSchema, descriptor)
            applyRequiredness(schema, descriptor)
        }
    }

    private fun normalizeResponses(operation: ObjectNode, key: OperationKey, protected: Boolean) {
        val responses = operation.objectNode("responses")
        responses.properties().forEach { (status, responseNode) ->
            val response = responseNode as? ObjectNode ?: return@forEach
            response.put("description", responseDescription(key, status))
            normalizeExampleKeys(response)
        }

        if (protected) {
            responses.putObject("401").put("${'$'}ref", "#/components/responses/Unauthorized")
        } else {
            responses.remove("401")
        }
    }

    private fun responseDescription(key: OperationKey, status: String): String = when {
        key == OperationKey("/v1/users/me", "get") && status == "200" -> "현재 사용자 조회 성공"
        key == OperationKey("/v1/users/me", "get") && status == "404" -> "사용자를 찾을 수 없음"
        status == "200" -> "요청 성공"
        status == "201" -> "생성 성공"
        status == "204" -> "처리 성공"
        status == "400" -> "잘못된 요청"
        status == "401" -> "인증 필요"
        status == "403" -> "권한 없음"
        status == "404" -> "요청한 리소스를 찾을 수 없음"
        status == "409" -> "요청 상태 충돌"
        else -> status
    }

    private fun normalizeExampleKeys(response: ObjectNode) {
        val examples = response.path("content").path("application/json").path("examples") as? ObjectNode ?: return
        val normalized = jsonMapper.createObjectNode()

        examples.properties().forEach { (_, exampleNode) ->
            val example = exampleNode.deepCopy<ObjectNode>()
            val rawValue = example.path("value")
            val value = if (rawValue.isTextual) {
                runCatching { jsonMapper.readTree(rawValue.asText()) }.getOrDefault(rawValue)
            } else {
                rawValue
            }
            example.set<JsonNode>("value", value)
            val key = value.path("error").path("code").asText().ifBlank { "SUCCESS" }
            normalized.set<ObjectNode>(key, example)
        }

        examples.removeAll()
        examples.setAll<ObjectNode>(normalized)
    }

    private fun applyFieldMetadata(root: ObjectNode, operation: ObjectNode, resource: ResourceMetadata) {
        val response = operation.path("responses").path(resource.status)
        val schemaNode = response.path("content").path("application/json").path("schema") as? ObjectNode ?: return
        val schema = resolveSchema(root, schemaNode) ?: return

        resource.responseFields.forEach { descriptor ->
            val fieldSchema = schemaAtPath(schema, descriptor.path, descriptor.type) ?: return@forEach
            applyAttributes(fieldSchema, descriptor)
            applyRequiredness(schema, descriptor)
        }
    }

    // optional은 required에서 제거하되, contractRequired면 snippet상 optional이어도 schema에서는 required를 보장한다.
    private fun applyRequiredness(schema: ObjectNode, descriptor: DescriptorMetadata) {
        val contractRequired = descriptor.attributes.path(DocsAttribute.CONTRACT_REQUIRED).asBoolean(false)
        when {
            contractRequired -> addToRequired(schema, descriptor.path)
            descriptor.optional -> removeOptionalFromRequired(schema, descriptor.path)
        }
    }

    private fun addToRequired(schema: ObjectNode, path: String) {
        val segments = path.split('.')
        val fieldName = segments.last().removeSuffix("[]")
        val parentPath = segments.dropLast(1).joinToString(".")
        val parent = if (parentPath.isBlank()) schema else schemaAtPath(schema, parentPath) ?: return
        val required = parent.path("required") as? ArrayNode ?: parent.putArray("required")
        if (required.none { it.asText() == fieldName }) required.add(fieldName)
    }

    private fun resolveSchema(root: ObjectNode, schemaNode: ObjectNode): ObjectNode? {
        val reference = schemaNode.path("${'$'}ref").asText()
        if (reference.isBlank()) return schemaNode
        val pointer = reference.removePrefix("#")
        return root.at(pointer) as? ObjectNode
    }

    private fun schemaAtPath(schema: ObjectNode, path: String, descriptorType: String = "OBJECT"): ObjectNode? {
        var current = schema
        val segments = path.split('.')

        segments.forEachIndexed { index, rawSegment ->
            val isArray = rawSegment.endsWith("[]")
            val segment = rawSegment.removeSuffix("[]")
            val properties = current.objectNode("properties")
            val child = properties.objectNode(segment)
            val isLast = index == segments.lastIndex

            if (isArray) {
                child.put("type", "array")
                current = child.objectNode("items").apply { put("type", "object") }
            } else {
                if (!isLast && !child.has("type")) child.put("type", "object")
                if (isLast && !child.has("type")) applyDescriptorType(child, descriptorType, segment)
                current = child
            }
        }
        return current
    }

    private fun applyDescriptorType(schema: ObjectNode, type: String, fieldName: String) {
        when (type) {
            "STRING" -> schema.put("type", "string")
            "NUMBER" -> schema.put("type", "number")
            "BOOLEAN" -> schema.put("type", "boolean")
            "ARRAY" -> schema.put("type", "array")
            "OBJECT" -> schema.put("type", "object")
            "NULL" -> schema.put("type", if (fieldName == "error" || fieldName == "data") "object" else "string")
        }
    }

    private fun applyAttributes(schema: ObjectNode, descriptor: DescriptorMetadata) {
        val attributes = descriptor.attributes
        if (descriptor.description.isNotBlank()) schema.put("description", descriptor.description)
        if (attributes.has(DocsAttribute.NULLABLE)) {
            schema.put("nullable", attributes.path(DocsAttribute.NULLABLE).asBoolean())
        }
        copyAttribute(attributes, DocsAttribute.EXAMPLE, schema, "example")
        copyAttribute(attributes, DocsAttribute.ENUM, schema, "enum")
        copyAttribute(attributes, DocsAttribute.FORMAT, schema, "format")
        copyAttribute(attributes, DocsAttribute.PATTERN, schema, "pattern")
        copyAttribute(attributes, DocsAttribute.MIN_LENGTH, schema, "minLength")
        copyAttribute(attributes, DocsAttribute.MAX_LENGTH, schema, "maxLength")
        copyAttribute(attributes, DocsAttribute.MINIMUM, schema, "minimum")
        copyAttribute(attributes, DocsAttribute.MAXIMUM, schema, "maximum")
        if (schema.path("format").asText() in setOf("int32", "int64")) schema.put("type", "integer")
    }

    private fun copyAttribute(source: JsonNode, sourceName: String, target: ObjectNode, targetName: String) {
        if (source.has(sourceName)) target.set<JsonNode>(targetName, source.path(sourceName))
    }

    private fun removeOptionalFromRequired(schema: ObjectNode, path: String) {
        val segments = path.split('.')
        val fieldName = segments.last().removeSuffix("[]")
        val parentPath = segments.dropLast(1).joinToString(".")
        val parent = if (parentPath.isBlank()) schema else schemaAtPath(schema, parentPath)
        val required = parent?.path("required") as? ArrayNode ?: return

        for (index in required.size() - 1 downTo 0) {
            if (required[index].asText() == fieldName) required.remove(index)
        }
    }

    private fun applyParameterMetadata(operation: ObjectNode, resource: ResourceMetadata) {
        val parameters = operation.path("parameters") as? ArrayNode ?: return
        val descriptors = resource.pathParameters.map { "path" to it } +
            resource.queryParameters.map { "query" to it }

        descriptors.forEach { (location, descriptor) ->
            val parameter = parameters
                .filterIsInstance<ObjectNode>()
                .firstOrNull {
                    it.path("name").asText() == descriptor.path && it.path("in").asText() == location
                } ?: return@forEach
            parameter.put("required", location == "path" || !descriptor.optional)
            val schema = parameter.objectNode("schema")
            applyAttributes(schema, descriptor)
            descriptor.attributes.get(DocsAttribute.EXAMPLE)?.let { parameter.set<JsonNode>("example", it) }
            schema.remove("example")
        }
    }

    private fun ObjectNode.objectNode(name: String): ObjectNode = get(name) as? ObjectNode ?: putObject(name)

    private data class OperationKey(val path: String, val method: String)

    private data class ResourceMetadata(
        val operationId: String,
        val key: OperationKey,
        val status: String,
        val requestFields: List<DescriptorMetadata>,
        val responseFields: List<DescriptorMetadata>,
        val pathParameters: List<DescriptorMetadata>,
        val queryParameters: List<DescriptorMetadata>,
    )

    private data class DescriptorMetadata(
        val path: String,
        val description: String,
        val optional: Boolean,
        val type: String,
        val attributes: JsonNode,
    )
}

package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemKind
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
    private val contextSnapshotKey =
        OperationKey("/internal/v1/notes/{noteId}/classification-snapshot", "get")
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

    /** 경로 + 해시로 지어낸 스키마 이름. 끝의 긴 숫자가 그 표시다. */
    private val GENERATED_NAME = Regex(""".*\d{6,}""")
    private val documentSuffix = Regex("_(Success|Unauthorized|Forbidden|BadRequest|[A-Z][A-Za-z0-9]*Exception)$")

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "source, snippets, target 경로가 필요합니다." }
        normalize(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]))
    }

    fun normalize(source: Path, snippets: Path, target: Path) {
        val root = yamlMapper.readTree(source.toFile()) as ObjectNode
        val resources = readResources(snippets)

        requireConsistentOperationDocs(resources)
        normalizeInfo(root)
        addCommonComponents(root)
        normalizeOperations(root, resources)
        normalizeAnalysisCallbackSchema(root)
        normalizeAnalysisCandidateLedgerSchemas(root)
        normalizeContextClassificationSchemas(root)
        normalizeEventStreamSchemas(root)
        extractAppErrorSchema(root)
        normalizeEnvelopeErrorSchemas(root)
        requireNamedSchemas(root)

        Files.createDirectories(target.parent)
        yamlMapper.writeValue(target.toFile(), root)
        if (source != target) source.deleteIfExists()
    }

    private fun normalizeContextClassificationSchemas(root: ObjectNode) {
        normalizeContextSnapshotQuery(root)
        val stream = checkNotNull(
            OpenApi3Normalizer::class.java.getResourceAsStream("/openapi/context-classification-schemas.yml"),
        )
        val source = stream.bufferedReader().use { it.readText() }.replace("__REF__", REF)
        val contractSchemas = yamlMapper.readTree(source) as ObjectNode
        val schemas = root.objectNode("components").objectNode("schemas")
        contractSchemas.properties().forEach { (name, schema) -> schemas.set<JsonNode>(name, schema) }
        normalizeContextSnapshotResponse(schemas.path("ContextClassificationSnapshotResponse"))
        normalizeContextRunResponse(schemas.path("ContextClassificationRunResponse"))
        normalizeContextCandidateSnapshotResponse(schemas.path("ContextCandidateSnapshotResponse"))
        normalizeContextCandidateRevisionHistoryResponse(
            schemas.path("ContextCandidateRevisionHistoryResponse"),
        )
    }

    private fun normalizeContextSnapshotQuery(root: ObjectNode) {
        val operation = root.path("paths").path(contextSnapshotKey.path).path(contextSnapshotKey.method)
        val parameters = operation.path("parameters") as? ArrayNode ?: return
        mapOf("afterSequence" to 0, "toSequence" to 1, "contextFromSequence" to 1).forEach { (name, minimum) ->
            val parameter = parameters.filterIsInstance<ObjectNode>()
                .firstOrNull { it.path("name").asText() == name && it.path("in").asText() == "query" }
                ?: return@forEach
            parameter.set<ObjectNode>("schema", integerSchema("int64").put("minimum", minimum))
        }
    }

    private fun normalizeContextSnapshotResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        val properties = jsonMapper.createObjectNode()
        data.set<ObjectNode>("properties", properties)
        data.put("additionalProperties", false)
        data.putArray("required").also { required ->
            listOf(
                "schemaVersion",
                "snapshotKey",
                "noteId",
                "meetingEnded",
                "maxSequence",
                "boundarySequence",
                "batch",
                "beforeSequence",
                "candidates",
            ).forEach(required::add)
        }
        properties.set<ObjectNode>("snapshotKey", refSchema("Sha256"))
        properties.set<ObjectNode>("noteId", refSchema("Tsid"))
        properties.set<ObjectNode>("batch", refSchema("SnapshotBatch"))
        properties.set<ObjectNode>("beforeSequence", arrayOfRef("SnapshotSegment"))
        properties.set<ObjectNode>("candidates", arrayOfRef("CandidateHead"))
        properties.set<ObjectNode>("maxSequence", integerSchema("int64").put("minimum", 0))
        properties.set<ObjectNode>(
            "schemaVersion",
            integerSchema().apply { putArray("enum").add(1) },
        )
        properties.set<ObjectNode>("meetingEnded", jsonMapper.createObjectNode().put("type", "boolean"))
        properties.set<ObjectNode>(
            "boundarySequence",
            integerSchema("int64").put("minimum", 0).put("nullable", true),
        )
    }

    private fun normalizeContextRunResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        val properties = jsonMapper.createObjectNode()
        data.set<ObjectNode>("properties", properties)
        data.put("additionalProperties", false)
        data.putArray("required").also { required ->
            listOf(
                "runKey",
                "payloadHash",
                "conflictingPayloadHash",
                "status",
                "appliedOperationCount",
                "appliedSemanticUnitCount",
                "appliedAt",
            ).forEach(required::add)
        }
        properties.set<ObjectNode>("runKey", refSchema("RunKey"))
        properties.set<ObjectNode>("payloadHash", refSchema("Sha256"))
        properties.set<ObjectNode>("conflictingPayloadHash", refSchema("Sha256").put("nullable", true))
        properties.set<ObjectNode>(
            "status",
            stringEnum(
                "IN_PROGRESS",
                "APPLIED",
                "PARTIAL_RECORDED",
                "REJECTED_OUTPUT",
            ),
        )
        properties.set<ObjectNode>("appliedOperationCount", boundedCountSchema())
        properties.set<ObjectNode>("appliedSemanticUnitCount", boundedCountSchema())
        properties.set<ObjectNode>("appliedAt", refSchema("UtcMillisTimestamp").put("nullable", true))
    }

    private fun normalizeContextCandidateSnapshotResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        data.put("additionalProperties", false)
        data.putArray("required").add("candidates").add("appliedRanges")
        data.putObject("properties").apply {
            set<ObjectNode>(
                "candidates",
                arrayOfRef("ContextCandidateRevision")
                    .put("description", "(createdSequence, candidateId) 오름차순. OPEN/CLOSED를 모두 포함한다."),
            )
            set<ObjectNode>(
                "appliedRanges",
                arrayOfRef("ContextClassificationAppliedRange")
                    .put("description", "(fromSequence, toSequence, runKey) 오름차순. successful run 전체다."),
            )
        }
    }

    private fun normalizeContextCandidateRevisionHistoryResponse(schema: JsonNode) {
        val data = schema.path("properties").path("data") as? ObjectNode ?: return
        data.put("additionalProperties", false)
        data.putArray("required").add("candidateId").add("revisions")
        data.putObject("properties").apply {
            set<ObjectNode>("candidateId", refSchema("Tsid"))
            set<ObjectNode>(
                "revisions",
                arrayOfRef("ContextCandidateRevision").put("description", "revision 오름차순"),
            )
        }
    }

    private fun boundedCountSchema() = integerSchema("int32").put("minimum", 0).put("maximum", 7)

    private fun refSchema(name: String) = jsonMapper.createObjectNode().put(REF, "#/components/schemas/$name")

    private fun arrayOfRef(name: String) = jsonMapper.createObjectNode().put("type", "array").apply {
        set<ObjectNode>("items", refSchema(name))
    }

    private fun integerSchema(format: String? = null) = jsonMapper.createObjectNode().put("type", "integer").apply {
        format?.let { put("format", it) }
    }

    private fun stringEnum(vararg values: String) = jsonMapper.createObjectNode().put("type", "string").apply {
        putArray("enum").also { enum -> values.forEach(enum::add) }
    }

    /**
     * 계약에 **지어낸 스키마 이름이 남았으면 여기서 멈춘다.**
     *
     * `restdocs-api-spec`은 schema 이름을 못 찾으면 경로 + 해시로 짓는다
     * (`v1-agent-chats-chatId-messages-553441631`). 그대로 나가면 계약을 읽는 쪽이 그
     * 이름으로 타입을 만들고, 경로가 바뀌면 이름도 같이 바뀐다.
     *
     * **성공 테스트만 이름을 줘도 안 된다** — 같은 path/method의 resource를 합칠 때
     * 이름이 갈리면 자동 이름으로 떨어진다. 그 operation의 오류 테스트에도 똑같이 준다.
     *
     * 이 판정을 생성 시점에 두는 이유는 **여기가 실제 계약을 보는 유일한 자리**이기
     * 때문이다. 테스트에도 같은 규칙이 있었지만 자기가 만든 fixture만 봐서, 실제 계약에
     * 남은 해시 둘을 못 잡았다.
     */
    private fun requireNamedSchemas(root: ObjectNode) {
        val schemas = root.at("/components/schemas")
        if (!schemas.isObject) return
        val generated = schemas.fieldNames().asSequence().filter { GENERATED_NAME.matches(it) }.toList()
        check(generated.isEmpty()) {
            "이름 없는 요청·응답 스키마가 있습니다: $generated — " +
                "그 operation의 모든 DocsTest에 requestSchema(Schema(\"…\"))를 주세요."
        }
    }

    /**
     * 같은 operation의 resource끼리 tag·summary·description이 다르면 여기서 멈춘다.
     *
     * `restdocs-api-spec`은 같은 path/method의 resource들을 병합할 때 어느 문구가 살아남는지를
     * snippet 열거 순서로 정한다. 그 순서는 보장이 없어서, 테스트가 추가되거나 환경이 바뀌면
     * 무관한 operation의 문구가 뒤집혀 계약 미러 diff에 잡음이 섞인다 (APP-515).
     *
     * 결정적으로 하나를 골라 조용히 덮지 않는 이유: 문구가 갈렸다는 것 자체가
     * "같은 operation의 모든 테스트에서 동일하게 유지한다"(support/docs/AGENTS.md) 위반이고,
     * 골라 주면 그 위반이 계속 쌓인다.
     */
    private fun requireConsistentOperationDocs(resources: List<ResourceMetadata>) {
        val conflicts = resources.groupBy { it.key }
            .filterValues { group -> group.distinctBy { Triple(it.tags, it.summary, it.description) }.size > 1 }
        check(conflicts.isEmpty()) {
            val detail = conflicts.entries.joinToString("\n") { (key, group) ->
                "  ${key.method.uppercase()} ${key.path} — ${group.map { it.operationId }.sorted().joinToString()}"
            }
            "같은 operation의 DocsTest끼리 tag·summary·description이 다릅니다:\n$detail\n" +
                "그 operation의 모든 테스트에서 동일하게 맞춰 주세요."
        }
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
                        tags = resource.path("tags").map { it.asText() },
                        summary = resource.path("summary").asText(),
                        description = resource.path("description").asText(),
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

        paths.properties().forEach { (_, pathItem) ->
            httpMethods.forEach { method ->
                val responses = pathItem.path(method).path("responses") as? ObjectNode ?: return@forEach
                responses.properties().forEach { (_, response) ->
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

        // 오류 응답의 data는 항상 null이다.
        (properties.path("data") as? ObjectNode)?.let(::narrowToAlwaysNull)
    }

    /**
     * 성공 응답 envelope의 `error`는 런타임에 **항상 null**이다. 그런데 descriptor의
     * `JsonFieldType.NULL`이 properties 없는 `type: object`로 떨어져 생성기가
     * `{ [key: string]: unknown } | null`이라는 가짜 객체 타입을 만든다.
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
        val description = schema.path("description").asText()
        schema.removeAll()
        schema.put("nullable", true)
        schema.putArray("enum").addNull()
        if (description.isNotBlank()) schema.put("description", description)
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
        schemas.set<ObjectNode>("AnalysisSection", analysisSectionSchema())
        schemas.set<ObjectNode>("MeetingItem", meetingItemSchema())
        schemas.set<ObjectNode>("CandidateRevisionReference", candidateRevisionReferenceSchema())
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
        putArray("required").add("analysisId").add("status").add("sections")
        putObject("properties").apply {
            set<ObjectNode>(
                "analysisId",
                refSchema("Tsid").put("description", "분석 Job을 특정하는 것은 경로 변수다. 이 필드는 읽지 않고 대조용으로만 온다"),
            )
            putObject("status").apply {
                put("type", "string")
                put("description", "SUCCEEDED 고정")
                putArray("enum").add("SUCCEEDED")
                put("example", "SUCCEEDED")
            }
            putObject("sections").apply {
                put("type", "array")
                put("description", "OVERVIEW · ACTION_ITEM · DECISION 세 섹션. 뽑을 것이 없어도 빠지지 않는다")
                putObject("items").put("${'$'}ref", "#/components/schemas/AnalysisSection")
            }
        }
    }

    // 섹션과 항목은 콜백 안에서만 쓰이는 모양이라 여기서 같이 만든다. DocsTest가 내는 것은
    // 평평한 필드 목록이라 `$ref`로 묶인 중첩 스키마가 안 나온다.
    private fun analysisSectionSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisSection")
        put("type", "object")
        putArray("required").add("kind").add("items")
        putObject("properties").apply {
            putObject("kind").apply {
                put("type", "string")
                put("description", "항목 종류")
                putArray("enum").apply { MeetingItemKind.entries.forEach { add(it.name) } }
                put("example", "OVERVIEW")
            }
            putObject("items").apply {
                put("type", "array")
                put("description", "그 섹션의 항목. 뽑을 것이 없었으면 빈 배열")
                putObject("items").put("${'$'}ref", "#/components/schemas/MeetingItem")
            }
        }
    }

    private fun meetingItemSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "MeetingItem")
        put("type", "object")
        putArray("required").add("content").add("evidence")
        putObject("properties").apply {
            putObject("content")
                .put("type", "string")
                .put("minLength", 1)
                .put("description", "항목 본문 한 줄. 빈 항목은 저장하지 않고 버린다")
                .put("example", "결제 실패율이 3%로 올랐다")
            putObject("evidence").apply {
                put("type", "array")
                put("description", "이 항목이 나온 전사 세그먼트 id. 못 찾았으면 빈 배열")
                put("maxItems", MeetingItemEvidence.MAX_POSITION + 1)
                putObject("items")
                    .put("type", "string")
                    .put("pattern", DocsFixtures.TSID_PATTERN)
                    .put("example", DocsFixtures.SEGMENT_ID)
            }
            putObject("sourceCandidates").apply {
                put("type", "array")
                put("description", "요청 원장에서 채택한 후보 revision. 생략 또는 빈 배열은 채택 없음이다")
                putObject("items").put("${'$'}ref", "#/components/schemas/CandidateRevisionReference")
            }
        }
    }

    private fun candidateRevisionReferenceSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "CandidateRevisionReference")
        put("type", "object")
        putArray("required").add("candidateId").add("revision")
        put("additionalProperties", false)
        putObject("properties").apply {
            putObject("candidateId")
                .put("type", "string")
                .put("pattern", DocsFixtures.TSID_PATTERN)
                .put("example", "0K9GVJT2C4Q2B")
            putObject("revision")
                .put("type", "integer")
                .put("format", "int64")
                .put("minimum", 1)
                .put("example", 9)
        }
    }

    private fun normalizeAnalysisCandidateLedgerSchemas(root: ObjectNode) {
        val schemas = root.objectNode("components").objectNode("schemas")
        schemas.set<ObjectNode>("AnalysisCandidateEvidenceLink", analysisCandidateEvidenceLinkSchema())
        schemas.set<ObjectNode>("AnalysisCandidateLedgerEntry", analysisCandidateLedgerEntrySchema())
        schemas.set<ObjectNode>("AnalysisCandidateLedger", analysisCandidateLedgerSchema())

        val contextData = schemas.path("InternalNoteContextResponse").path("properties").path("data") as? ObjectNode
        val contextProperties = contextData?.path("properties") as? ObjectNode
        contextProperties?.set<ObjectNode>("candidateLedger", schemaRef("AnalysisCandidateLedger"))
        (contextData?.path("required") as? ArrayNode)?.let { required ->
            val kept = required.filterNot { it.asText() == "candidateLedger" }
            required.removeAll()
            kept.forEach(required::add)
        }

        replaceSourceCandidateArrays(schemas)
    }

    private fun replaceSourceCandidateArrays(node: JsonNode) {
        if (node !is ObjectNode) return
        (node.path("properties") as? ObjectNode)?.path("sourceCandidates")?.let { sourceCandidates ->
            if (sourceCandidates is ObjectNode) {
                sourceCandidates.put("type", "array")
                sourceCandidates.set<ObjectNode>("items", schemaRef("CandidateRevisionReference"))
            }
        }
        node.properties().forEach { (_, child) -> replaceSourceCandidateArrays(child) }
    }

    private fun analysisCandidateLedgerSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateLedger")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").add("snapshotKey").add("candidates")
        putObject("properties").apply {
            set<ObjectNode>("snapshotKey", refSchema("Sha256"))
            set<ObjectNode>("candidates", arrayOfRef("AnalysisCandidateLedgerEntry"))
        }
    }

    private fun analysisCandidateLedgerEntrySchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateLedgerEntry")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").apply {
            listOf(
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
            ).forEach(::add)
        }
        putObject("properties").apply {
            set<ObjectNode>("candidateId", refSchema("Tsid"))
            set<ObjectNode>("revision", integerSchema("int64").put("minimum", 1))
            set<ObjectNode>(
                "kind",
                stringEnum("AGENDA", "DECISION", "ACTION_ITEM", "ISSUE", "QUESTION", "STATUS_REPORT", "INSIGHT"),
            )
            set<ObjectNode>("status", stringEnum("OPEN", "CLOSED"))
            set<ObjectNode>(
                "closeReason",
                stringEnum("RETRACTED", "RESOLVED").put("nullable", true).apply { withArray("enum").addNull() },
            )
            set<ObjectNode>("content", jsonMapper.createObjectNode().put("type", "string").put("maxLength", 500))
            set<ObjectNode>("evidenceLinks", arrayOfRef("AnalysisCandidateEvidenceLink"))
            set<ObjectNode>("createdSequence", integerSchema("int64").put("minimum", 1).put("nullable", true))
            set<ObjectNode>("lastEvidenceSequence", integerSchema("int64").put("minimum", 1).put("nullable", true))
            set<ObjectNode>("aiSemanticRevisionCount", integerSchema("int32").put("minimum", 0).put("nullable", true))
        }
        putArray("oneOf").apply {
            addObject().apply {
                put("title", "OpenCandidate")
                putArray("required").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("status").put("type", "string").putArray("enum").add("OPEN")
                    putObject("closeReason").put("nullable", true).putArray("enum").addNull()
                }
            }
            addObject().apply {
                put("title", "RetractedCandidate")
                putArray("required").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("status").put("type", "string").putArray("enum").add("CLOSED")
                    putObject("closeReason").put("type", "string").putArray("enum").add("RETRACTED")
                }
            }
            addObject().apply {
                put("title", "ResolvedQuestion")
                putArray("required").add("kind").add("status").add("closeReason")
                putObject("properties").apply {
                    putObject("kind").put("type", "string").putArray("enum").add("QUESTION")
                    putObject("status").put("type", "string").putArray("enum").add("CLOSED")
                    putObject("closeReason").put("type", "string").putArray("enum").add("RESOLVED")
                }
            }
        }
    }

    private fun analysisCandidateEvidenceLinkSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisCandidateEvidenceLink")
        put("type", "object")
        put("additionalProperties", false)
        putArray("required").add("segmentId").add("sequence").add("role")
        putObject("properties").apply {
            set<ObjectNode>("segmentId", refSchema("Tsid"))
            set<ObjectNode>("sequence", integerSchema("int64").put("minimum", 1))
            set<ObjectNode>("role", stringEnum("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES"))
        }
    }

    private fun analysisFailedCallbackSchema(): ObjectNode = jsonMapper.createObjectNode().apply {
        put("title", "AnalysisFailedCallback")
        put("type", "object")
        putArray("required").add("analysisId").add("status").add("error")
        putObject("properties").apply {
            set<ObjectNode>(
                "analysisId",
                refSchema("Tsid").put("description", "분석 Job을 특정하는 것은 경로 변수다. 이 필드는 읽지 않고 대조용으로만 온다"),
            )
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

        // 공통 401("인증이 필요합니다")은 보호 operation에만 붙인다. **public operation에 남아
        // 있는 401은 지우지 않는다** — 공통 401은 위 분기에서만 추가되므로, 여기 있는 401은
        // DocsTest가 실제로 문서화한 것이다. 지우면 /v1/auth/refresh의 INVALID_REFRESH_TOKEN처럼
        // 인증 자체가 유스케이스인 경로의 실패 응답이 계약에서 통째로 사라진다 (APP-347).
        if (protected) {
            responses.putObject("401").put("${'$'}ref", "#/components/responses/Unauthorized")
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
        copyAttribute(attributes, DocsAttribute.MAX_ITEMS, schema, "maxItems")
        applyItemSchema(schema, attributes)
        if (schema.path("format").asText() in setOf("int32", "int64")) schema.put("type", "integer")
    }

    /**
     * 배열 원소 스키마를 통째로 다시 쓴다. restdocs-api-spec 은 예시 payload 만 보고
     * `items` 를 `oneOf[object|boolean|string|number]` 로 만드는데, 그대로 두면 생성
     * 클라이언트가 `unknown[]` 을 만들어 **런타임이 거부하는 값을 타입이 통과시킨다.**
     */
    private fun applyItemSchema(schema: ObjectNode, attributes: JsonNode) {
        if (!attributes.has(DocsAttribute.ITEM_TYPE)) return
        val items = jsonMapper.createObjectNode()
        items.put("type", attributes.path(DocsAttribute.ITEM_TYPE).asText())
        copyAttribute(attributes, DocsAttribute.ITEM_PATTERN, items, "pattern")
        copyAttribute(attributes, DocsAttribute.ITEM_EXAMPLE, items, "example")
        schema.set<ObjectNode>("items", items)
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
        val tags: List<String>,
        val summary: String,
        val description: String,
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

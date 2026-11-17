package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import com.heymoa.support.docs.OpenApiSchemaBuilders.referencedSchemaNames
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.yaml.YAMLFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists

object OpenApi3Normalizer {
    private val yamlMapper = ObjectMapper(YAMLFactory())

    private val GENERATED_NAME = Regex(""".*\d{6,}""")

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "source, snippets, target 경로가 필요합니다." }
        normalize(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]))
    }

    fun normalize(source: Path, snippets: Path, target: Path) {
        val root = yamlMapper.readTree(source.toFile()) as ObjectNode
        val resources = DescriptorMetadataApplier.readResources(snippets)

        requireConsistentOperationDocs(resources)
        normalizeInfo(root)
        addCommonComponents(root)
        OperationNormalizer.normalize(root, resources)
        SharedSchemaHoister.normalize(root)
        NoteShareMailMultipartSchema.normalize(root)
        AnalysisCandidateLedgerSchemas.normalize(root)
        ProposalSchemaNormalizer.normalize(root)
        ErrorEnvelopeNormalizer.normalizeEventStreamSchemas(root)
        ErrorEnvelopeNormalizer.extractAppErrorSchema(root)
        ErrorEnvelopeNormalizer.normalizeEnvelopeErrorSchemas(root)
        requireNamedSchemas(root)
        requireResolvableRefs(root)

        sortSchemas(root)

        Files.createDirectories(target.parent)
        yamlMapper.writeValue(target.toFile(), root)
        if (source != target) source.deleteIfExists()
    }

    /** 삽입 순서는 도구 체인(예: Jackson 2→3)이 바뀌면 같이 바뀌어 가짜 diff 가 납니다. `schemas` 는 맵이라 정렬해도 계약은 같습니다. */
    private fun sortSchemas(root: ObjectNode) {
        val schemas = root.at("/components/schemas") as? ObjectNode ?: return
        val sorted = schemas.properties().sortedBy { it.key }
        schemas.removeAll()
        sorted.forEach { (name, schema) -> schemas.set(name, schema) }
    }

    /**
     * restdocs-api-spec 은 schema 이름을 못 찾으면 경로 + 해시로 짓습니다. 같은 path/method 의 resource 를 합칠 때 이름이 갈려도
     * 그렇게 되므로 그 operation 의 오류 테스트에도 같은 이름을 줍니다.
     */
    private fun requireNamedSchemas(root: ObjectNode) {
        val schemas = root.at("/components/schemas")
        if (!schemas.isObject) return
        val generated = schemas.propertyNames().asSequence().filter { GENERATED_NAME.matches(it) }.toList()
        check(generated.isEmpty()) {
            "이름 없는 요청·응답 스키마가 있습니다: $generated — " +
                "그 operation의 모든 DocsTest에 requestSchema(Schema(\"…\"))를 주세요."
        }
    }

    private fun requireResolvableRefs(root: ObjectNode) {
        val schemas = root.at("/components/schemas")
        if (!schemas.isObject) return
        val defined = schemas.propertyNames().asSequence().toSet()
        val missing = (referencedSchemaNames(root) - defined).sorted()
        check(missing.isEmpty()) {
            "정의 없는 스키마를 참조합니다: $missing — proposal-schemas.yml에 심거나 그 참조를 지우세요."
        }
    }

    /** restdocs-api-spec 은 같은 operation 의 resource 를 합칠 때 snippet 열거 순서(보장 없음)로 문구를 고릅니다. 그래서 갈리면 멈춥니다. */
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
        schemas.set("AppErrorResponse", ErrorEnvelopeNormalizer.appErrorResponseSchema())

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
                            .set("value", unauthorizedExample)
                    }
            }
    }
}

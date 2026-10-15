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

    /** 경로 + 해시로 지어낸 스키마 이름. 끝의 긴 숫자가 그 표시다. */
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
        ProjectAnalysisCallbackSchemas.normalize(root)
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

    /**
     * `components.schemas` 를 이름순으로 고정합니다.
     *
     * **없으면 삽입 순서가 그대로 나가고, 그 순서는 도구 체인이 바뀌면 같이 바뀝니다.** 실제로
     * Jackson 2 → 3 에서 내용은 한 줄도 안 달라졌는데 순서만 뒤집혀 **10,817줄짜리 가짜 diff** 가
     * 나왔습니다. 미러를 갱신하는 사람이 그 안에서 진짜 변경을 골라낼 수 없습니다.
     *
     * OpenAPI 의 `schemas` 는 맵이라 순서에 의미가 없으므로 정렬이 계약을 바꾸지 않습니다.
     */
    private fun sortSchemas(root: ObjectNode) {
        val schemas = root.at("/components/schemas") as? ObjectNode ?: return
        val sorted = schemas.properties().sortedBy { it.key }
        schemas.removeAll()
        sorted.forEach { (name, schema) -> schemas.set(name, schema) }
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
        val generated = schemas.propertyNames().asSequence().filter { GENERATED_NAME.matches(it) }.toList()
        check(generated.isEmpty()) {
            "이름 없는 요청·응답 스키마가 있습니다: $generated — " +
                "그 operation의 모든 DocsTest에 requestSchema(Schema(\"…\"))를 주세요."
        }
    }

    /**
     * **정의 없는 스키마를 참조하면 여기서 멈춘다.**
     *
     * 이름만 참조하고 스키마를 안 심으면 계약 파일은 멀쩡해 보이는데 읽는 쪽에서 깨진다 —
     * `pnpm orval`이 `INVALID_REFERENCE`로 멈추고 web의 생성 클라이언트가 **통째로 사라진다.**
     * `Sha256`이 실제로 그렇게 나갔고, 그 사이 web 사본은 그 스키마를 쓰는 가지를 통째로
     * 빼는 것으로 넘어가 있었다.
     *
     * [requireNamedSchemas]는 **정의된 것의 이름**만 보므로 이 자리를 못 본다.
     */
    private fun requireResolvableRefs(root: ObjectNode) {
        val schemas = root.at("/components/schemas")
        if (!schemas.isObject) return
        val defined = schemas.propertyNames().asSequence().toSet()
        val missing = (referencedSchemaNames(root) - defined).sorted()
        check(missing.isEmpty()) {
            "정의 없는 스키마를 참조합니다: $missing — proposal-schemas.yml에 심거나 그 참조를 지우세요."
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

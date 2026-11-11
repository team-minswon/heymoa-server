package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.httpMethods
import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

internal data class OperationKey(val path: String, val method: String)

internal object OperationNormalizer {
    private val publicOperations = setOf(
        OperationKey("/v1/auth/session", "get"),
        OperationKey("/v1/auth/desktop/start", "post"),
        OperationKey("/v1/auth/desktop/exchange", "post"),
        OperationKey("/v1/auth/desktop/authorize", "get"),
        OperationKey("/v1/auth/refresh", "post"),
        OperationKey("/v1/auth/logout", "post"),
        OperationKey("/v1/integrations/{provider}/callback", "get"),
        OperationKey("/v1/mail/unsubscribe", "get"),
        OperationKey("/v1/mail/unsubscribe", "post"),
        OperationKey("/v1/billing/returns/success", "get"),
        OperationKey("/v1/billing/returns/fail", "get"),
    )

    private val refreshTokenCookieOperations = setOf(
        OperationKey("/v1/auth/refresh", "post"),
        OperationKey("/v1/auth/logout", "post"),
    )
    private const val INTERNAL_PATH_PREFIX = "/internal/"
    private val documentSuffix = Regex("_(Success|Unauthorized|Forbidden|BadRequest|[A-Z][A-Za-z0-9]*Exception)$")

    fun normalize(root: ObjectNode, resources: List<ResourceMetadata>) {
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
        val currentId = operation.path("operationId").asString()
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
            DescriptorMetadataApplier.apply(root, operation, resource)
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
            .firstOrNull { it.path("name").asString().equals("Cookie", ignoreCase = true) }
            ?: return

        cookieHeader.put("name", "refresh_token")
        cookieHeader.put("in", "cookie")
        val rawExample = cookieHeader.path("example").asString()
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
            if (value.isString) {
                runCatching { jsonMapper.readTree(value.asString()) }
                    .getOrNull()
                    ?.let { example.set("value", it) }
            }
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
            val example = exampleNode.deepCopy() as ObjectNode
            val rawValue = example.path("value")
            val value = if (rawValue.isString) {
                runCatching { jsonMapper.readTree(rawValue.asString()) }.getOrDefault(rawValue)
            } else {
                rawValue
            }
            example.set("value", value)
            val key = value.path("error").path("code").asString().ifBlank { "SUCCESS" }
            normalized.set(key, example)
        }

        examples.removeAll()
        examples.setAll(normalized)
    }
}

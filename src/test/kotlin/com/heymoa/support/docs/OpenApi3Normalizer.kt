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
    private val credentialCookies = mapOf(
        OperationKey("/v1/auth/refresh", "post") to CredentialCookie("refresh_token", DocsFixtures.REFRESH_TOKEN),
        OperationKey("/v1/auth/logout", "post") to CredentialCookie("refresh_token", DocsFixtures.REFRESH_TOKEN),
        OperationKey("/v1/auth/signup/context", "get") to
            CredentialCookie("signup_ticket", "signup-ticket-example"),
        OperationKey("/v1/auth/signup/confirm", "post") to
            CredentialCookie("signup_ticket", "signup-ticket-example"),
    )
    private val publicOperations = credentialCookies.keys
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

        components.objectNode("securitySchemes")
            .putObject("accessCookie")
            .apply {
                put("type", "apiKey")
                put("in", "cookie")
                put("name", "access_token")
                put("description", "로그인 후 발급되는 HttpOnly access token 쿠키")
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
                    putObject("code").put("type", "string")
                    putObject("message").put("type", "string")
                    putObject("details").apply {
                        put("type", "array")
                        put("nullable", true)
                        putObject("items").apply {
                            put("type", "object")
                            putArray("required").add("field").add("message")
                            putObject("properties").apply {
                                putObject("field").put("type", "string")
                                putObject("message").put("type", "string")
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

        if (key in publicOperations) {
            operation.putArray("security")
        } else {
            operation.putArray("security").addObject().putArray("accessCookie")
        }

        resources.forEach { resource ->
            applyRequestFieldMetadata(root, operation, resource)
            applyFieldMetadata(root, operation, resource)
            applyParameterMetadata(operation, resource)
        }
        normalizeRequestExamples(operation)
        normalizeCredentialCookie(operation, key)
        normalizeResponses(
            operation = operation,
            key = key,
            protected = key !in publicOperations,
            hasExplicitUnauthorized = resources.any { it.status == "401" },
        )
    }

    private fun normalizeCredentialCookie(operation: ObjectNode, key: OperationKey) {
        val credentialCookie = credentialCookies[key] ?: return
        val parameters = operation.path("parameters") as? ArrayNode ?: return
        val cookieHeader = parameters
            .filterIsInstance<ObjectNode>()
            .firstOrNull { it.path("name").asText().equals("Cookie", ignoreCase = true) }
            ?: return

        cookieHeader.put("name", credentialCookie.name)
        cookieHeader.put("in", "cookie")
        val rawExample = cookieHeader.path("example").asText()
        val example = rawExample
            .substringAfter("${credentialCookie.name}=", rawExample)
            .ifBlank { credentialCookie.defaultExample }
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
            if (
                descriptor.optional &&
                !descriptor.attributes.path(DocsAttribute.CONTRACT_REQUIRED).asBoolean(false)
            ) {
                removeOptionalFromRequired(schema, descriptor.path)
            }
        }
    }

    private fun normalizeResponses(
        operation: ObjectNode,
        key: OperationKey,
        protected: Boolean,
        hasExplicitUnauthorized: Boolean,
    ) {
        val responses = operation.objectNode("responses")
        responses.properties().forEach { (status, responseNode) ->
            val response = responseNode as? ObjectNode ?: return@forEach
            response.put("description", responseDescription(key, status))
            normalizeExampleKeys(response)
        }

        if (protected) {
            responses.putObject("401").put("${'$'}ref", "#/components/responses/Unauthorized")
        } else if (!hasExplicitUnauthorized) {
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
            if (
                descriptor.optional &&
                !descriptor.attributes.path(DocsAttribute.CONTRACT_REQUIRED).asBoolean(false)
            ) {
                removeOptionalFromRequired(schema, descriptor.path)
            }
        }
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

    private data class CredentialCookie(val name: String, val defaultExample: String)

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

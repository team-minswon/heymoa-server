package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

internal data class ResourceMetadata(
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

internal data class DescriptorMetadata(
    val path: String,
    val description: String,
    val optional: Boolean,
    val type: String,
    val attributes: JsonNode,
)

internal object DescriptorMetadataApplier {
    fun apply(root: ObjectNode, operation: ObjectNode, resource: ResourceMetadata) {
        applyRequestFieldMetadata(root, operation, resource)
        applyFieldMetadata(root, operation, resource)
        applyParameterMetadata(operation, resource)
    }

    fun readResources(snippets: Path): List<ResourceMetadata> {
        if (!Files.exists(snippets)) return emptyList()

        return Files.walk(snippets).use { paths ->
            paths
                .filter { it.isRegularFile() && it.name == "resource.json" }
                .map { jsonMapper.readTree(it.toFile()) }
                .map { resource ->
                    val request = resource.path("request")
                    val response = resource.path("response")
                    ResourceMetadata(
                        operationId = resource.path("operationId").asString(),
                        key = OperationKey(
                            path = request.path("path").asString(),
                            method = request.path("method").asString().lowercase(),
                        ),
                        status = response.path("status").asString(),
                        tags = resource.path("tags").values().map { it.asString() },
                        summary = resource.path("summary").asString(),
                        description = resource.path("description").asString(),
                        requestFields = readDescriptors(request.path("requestFields")),
                        responseFields = readDescriptors(response.path("responseFields")),
                        pathParameters = readDescriptors(request.path("pathParameters")),
                        queryParameters = readDescriptors(request.path("queryParameters")),
                    )
                }
                .toList()
        }
    }

    private fun readDescriptors(node: JsonNode): List<DescriptorMetadata> = node.values().map { descriptor ->
        DescriptorMetadata(
            path = descriptor.path("path").asString(descriptor.path("name").asString()),
            description = descriptor.path("description").asString(),
            optional = descriptor.path("optional").asBoolean(false),
            type = descriptor.path("type").asString(),
            attributes = descriptor.path("attributes"),
        )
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
        if (required.none { it.asString() == fieldName }) required.add(fieldName)
    }

    private fun resolveSchema(root: ObjectNode, schemaNode: ObjectNode): ObjectNode? {
        val reference = schemaNode.path("${'$'}ref").asString()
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
        copyAttribute(attributes, DocsAttribute.SCHEMA_REF, schema, SharedSchemaHoister.MARKER)
        applyItemSchema(schema, attributes)
        if (schema.path("format").asString() in setOf("int32", "int64")) schema.put("type", "integer")
    }

    /**
     * 배열 원소 스키마를 통째로 다시 쓴다. restdocs-api-spec 은 예시 payload 만 보고
     * `items` 를 `oneOf[object|boolean|string|number]` 로 만드는데, 그대로 두면 생성
     * 클라이언트가 `unknown[]` 을 만들어 **런타임이 거부하는 값을 타입이 통과시킨다.**
     */
    private fun applyItemSchema(schema: ObjectNode, attributes: JsonNode) {
        if (!attributes.has(DocsAttribute.ITEM_TYPE)) return
        val items = jsonMapper.createObjectNode()
        items.put("type", attributes.path(DocsAttribute.ITEM_TYPE).asString())
        copyAttribute(attributes, DocsAttribute.ITEM_PATTERN, items, "pattern")
        copyAttribute(attributes, DocsAttribute.ITEM_EXAMPLE, items, "example")
        copyAttribute(attributes, DocsAttribute.ITEM_ENUM, items, "enum")
        // 응답 필드는 descriptor 타입이 이미 array 를 준다. **query 파라미터는 못 준다** —
        // restdocs-api-spec 의 parameter 타입에 array 가 없어서, 반복 파라미터가 단일 문자열로
        // 생성되고 계약을 읽는 쪽이 목록을 표현할 수 없게 된다.
        schema.put("type", "array")
        schema.set("items", items)
    }

    private fun copyAttribute(source: JsonNode, sourceName: String, target: ObjectNode, targetName: String) {
        if (source.has(sourceName)) target.set(targetName, source.path(sourceName))
    }

    private fun removeOptionalFromRequired(schema: ObjectNode, path: String) {
        val segments = path.split('.')
        val fieldName = segments.last().removeSuffix("[]")
        val parentPath = segments.dropLast(1).joinToString(".")
        val parent = if (parentPath.isBlank()) schema else schemaAtPath(schema, parentPath)
        val required = parent?.path("required") as? ArrayNode ?: return

        for (index in required.size() - 1 downTo 0) {
            if (required[index].asString() == fieldName) required.remove(index)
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
                    it.path("name").asString() == descriptor.path && it.path("in").asString() == location
                } ?: return@forEach
            parameter.put("required", location == "path" || !descriptor.optional)
            val schema = parameter.objectNode("schema")
            applyAttributes(schema, descriptor)
            // 반복 query 파라미터는 `a=1&a=2` 로 나간다. 기본값과 같지만 계약에 적어야 생성기가
            // 배열을 그 형태로 직렬화한다.
            if (schema.path("type").asString() == "array" && location == "query") {
                parameter.put("style", "form")
                parameter.put("explode", true)
            }
            descriptor.attributes.get(DocsAttribute.EXAMPLE)?.let { parameter.set("example", it) }
            schema.remove("example")
        }
    }
}

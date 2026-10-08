package com.heymoa.support.docs

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode

internal object OpenApiSchemaBuilders {
    val jsonMapper = ObjectMapper()
    val httpMethods = setOf("get", "post", "put", "patch", "delete")
    const val REF = "${'$'}ref"
    const val SCHEMA_REF_PREFIX = "#/components/schemas/"

    fun boundedCountSchema() = integerSchema("int32").put("minimum", 0).put("maximum", 7)

    fun refSchema(name: String) = jsonMapper.createObjectNode().put(REF, "#/components/schemas/$name")

    fun arrayOfRef(name: String) = jsonMapper.createObjectNode().put("type", "array").apply {
        set("items", refSchema(name))
    }

    fun integerSchema(format: String? = null) = jsonMapper.createObjectNode().put("type", "integer").apply {
        format?.let { put("format", it) }
    }

    fun stringEnum(vararg values: String) = jsonMapper.createObjectNode().put("type", "string").apply {
        putArray("enum").also { enum -> values.forEach(enum::add) }
    }

    /** 문서 어디에서든 `#/components/schemas/…` 로 가리키는 이름들. */
    fun referencedSchemaNames(root: JsonNode): Set<String> {
        val names = mutableSetOf<String>()

        fun walk(node: JsonNode) {
            node.path(REF).takeIf { it.isString }?.asString()
                ?.takeIf { it.startsWith(SCHEMA_REF_PREFIX) }
                ?.removePrefix(SCHEMA_REF_PREFIX)
                ?.let(names::add)
            node.forEach(::walk)
        }
        walk(root)
        return names
    }
}

internal fun ObjectNode.objectNode(name: String): ObjectNode = get(name) as? ObjectNode ?: putObject(name)

package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

/** restdocs-api-spec 은 descriptor 로 만든 중첩 객체를 자리마다 인라인으로 둬 생성 타입 이름이 갈립니다. 표시한 객체를 공유 스키마로 올립니다. */
internal object SharedSchemaHoister {
    const val MARKER = "x-heymoa-schema-ref"
    private val PER_SITE = setOf("description", "nullable", MARKER)

    fun normalize(root: ObjectNode) {
        val hoisted = linkedMapOf<String, ObjectNode>()
        visit(root.path("components").path("schemas"), hoisted)
        root.path("paths").let { visit(it, hoisted) }
        if (hoisted.isEmpty()) return
        val schemas = root.objectNode("components").objectNode("schemas")
        hoisted.forEach { (name, body) ->
            check(!schemas.has(name)) { "올릴 스키마 이름 $name 이 이미 있습니다" }
            schemas.set(name, body)
        }
    }

    private fun visit(node: JsonNode, hoisted: MutableMap<String, ObjectNode>) {
        when (node) {
            is ObjectNode -> node.properties().toList().forEach { (key, child) ->
                val name = (child as? ObjectNode)?.path(MARKER)?.asString().orEmpty()
                if (name.isNotBlank()) {
                    node.set(key, hoist(name, child as ObjectNode, hoisted))
                } else {
                    visit(child, hoisted)
                }
            }

            is ArrayNode -> node.forEach { visit(it, hoisted) }

            else -> Unit
        }
    }

    private fun hoist(name: String, site: ObjectNode, hoisted: MutableMap<String, ObjectNode>): ObjectNode {
        val body = site.deepCopy().apply { PER_SITE.forEach { remove(it) } }
        val previous = hoisted.putIfAbsent(name, body)
        check(previous == null || previous == body) {
            "같은 이름 $name 으로 올리는 모양이 자리마다 다릅니다:\n$previous\n$body"
        }
        return jsonMapper.createObjectNode().apply {
            putArray("allOf").addObject().put("${'$'}ref", "#/components/schemas/$name")
            site.get("description")?.let { set("description", it) }
            site.get("nullable")?.let { set("nullable", it) }
        }
    }
}

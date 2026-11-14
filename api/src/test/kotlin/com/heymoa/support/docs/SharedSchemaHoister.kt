package com.heymoa.support.docs

import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

/**
 * 여러 응답에 인라인으로 반복되는 같은 모양을 이름 있는 스키마 하나로 올린다(APP-1620).
 *
 * restdocs-api-spec 은 필드 descriptor 로 만든 중첩 객체를 자리마다 인라인으로 둔다. 그대로 나가면
 * 생성 클라이언트가 같은 모양에 자리마다 다른 타입 이름(`…TasksItemAssignee`)을 붙여, 화면이
 * 둘을 오가는 변환 함수를 따로 만든다. descriptor 에 [DocsAttribute.SCHEMA_REF] 를 단 객체를
 * 여기서 `components.schemas` 로 옮기고 그 자리를 `allOf` 참조로 바꾼다.
 *
 * 자리마다 다른 것은 설명과 nullable 뿐이라 그 둘은 참조 옆에 남긴다. 나머지가 한 자리라도 다르면
 * 같은 이름에 두 모양이 생기는 것이라 여기서 멈춘다 — 조용히 하나를 고르면 다른 자리의 계약이 바뀐다.
 */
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

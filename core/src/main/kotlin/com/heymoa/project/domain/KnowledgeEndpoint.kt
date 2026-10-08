package com.heymoa.project.domain

/** 관계 끝점이 가리키는 표. 노드는 확정된 검토 항목, 할 일은 [ProjectTask] 다. */
enum class KnowledgeEndpointKind { NODE, TASK }

/** 판은 두지 않는다. 노드는 동결 뒤 판이 바뀌지 않고, 할 일은 조회가 현재 판으로 채운다. */
data class KnowledgeEndpoint(val kind: KnowledgeEndpointKind, val id: String)

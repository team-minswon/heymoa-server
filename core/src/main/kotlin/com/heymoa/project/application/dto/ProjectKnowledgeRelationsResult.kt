package com.heymoa.project.application.dto

/** 몇 번째 홉에서 처음 닿았는지를 관계에 붙인다. 같은 관계를 두 번 담지 않으므로 값이 하나다. */
data class TraversedKnowledgeRelation(val hop: Int, val relation: ProjectKnowledgeRelation)

/**
 * 확장 결과. **끝점 항목만 싣고 근거는 안 싣는다** — 무엇이 무엇과 이어졌는지가 이 조회의 전부이고,
 * 연결에 의미를 붙이는 것은 부르는 쪽이다.
 */
data class ProjectKnowledgeRelationsResult(
    val approvalVersion: Long,
    val relations: List<TraversedKnowledgeRelation>,
    val items: List<ProjectKnowledgeItem>,
    val truncated: Boolean,
    val truncatedAtHop: Int?,
    val stopReason: KnowledgeTraversalStop = KnowledgeTraversalStop.EXHAUSTED,
    val reachedDepth: Int = 0,
    val continuations: List<KnowledgeTraversalContinuation> = emptyList(),
    val matchedItemIds: Set<String> = emptySet(),
    val relationQueries: Int = 0,
)

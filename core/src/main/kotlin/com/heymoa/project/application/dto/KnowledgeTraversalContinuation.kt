package com.heymoa.project.application.dto

enum class KnowledgeTraversalStop { EXHAUSTED, DEPTH, LIMIT, TARGET_FOUND, NODE_LIMIT, QUERY_LIMIT, TIME_LIMIT }

/** 관계 ID 위치와 남은 홉입니다. 서버에 저장하거나 소비하지 않습니다. */
data class KnowledgeTraversalContinuation(
    val itemIds: List<String>,
    val afterRelationId: String?,
    val remainingHops: Int,
    val hopOffset: Int,
)

data class KnowledgeTraversalOptions(
    val noteIds: Set<String>? = null,
    val afterRelationId: String? = null,
    val maxNodes: Int = Int.MAX_VALUE,
    val maxQueries: Int = Int.MAX_VALUE,
    val maxMillis: Long = Long.MAX_VALUE,
    val includeRoots: Boolean = false,
    val stopOnTarget: Boolean = true,
)

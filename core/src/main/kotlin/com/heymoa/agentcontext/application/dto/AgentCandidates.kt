package com.heymoa.agentcontext.application.dto

data class AgentCandidates<T>(
    val items: List<T>,
    val nextCandidateIndex: Int?,
    val examinedThroughCandidateIndex: Int,
    val batchExhausted: Boolean,
)

internal fun <T, K> List<T>.toCandidatePage(candidates: List<K>, limit: Int, key: (T) -> K): AgentCandidates<T> {
    val selected = take(limit)
    val next = if (size > limit) candidates.indexOf(key(selected.last())) + 1 else null
    val examinedThrough = if (next == null) candidates.size else candidates.indexOf(key(last())) + 1
    return AgentCandidates(selected, next, examinedThrough, next == null)
}
